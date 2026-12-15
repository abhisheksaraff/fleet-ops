package com.fleetops.eval;

import com.fleetops.app.AppContext;
import com.fleetops.app.FleetLayout;
import com.fleetops.app.SimulationRig;
import com.fleetops.debrief.Debrief;
import com.fleetops.domain.fleet.Fleet;
import com.fleetops.domain.geo.GeoArea;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.domain.incident.Severity;
import com.fleetops.eval.Request.Kind;
import com.fleetops.intel.Assessment;
import com.fleetops.intel.IntelligenceService;
import com.fleetops.intel.TaskReports;
import com.fleetops.mission.Mission;
import com.fleetops.mission.MissionControl;
import com.fleetops.mission.MissionException;
import com.fleetops.mission.MissionReport;
import com.fleetops.plan.MissionPlan;
import com.fleetops.plan.PlanningContext;
import com.fleetops.plan.PlanningException;
import com.fleetops.plan.ResponseDecision;
import com.fleetops.safety.SafetyPolicy;
import com.fleetops.strategy.SearchStrategy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Supplier;

/**
 * One conversation about rescues. It keeps one fleet, one current incident and one plan alive between
 * messages, so "use 3 drones instead" or "approve" act on what was said before.
 *
 * <p>A new report is checked and planned, then waits: nothing is launched until the user clearly asks for
 * it. Every change goes through {@link MissionControl#revise}, so the safety checks always apply. A mission
 * is simulated from start to end within the message that launches it.
 */
public final class RescueSession {

    private static final double DEPOT_KM = 30;
    /** An idle fleet is moved when the next incident is further than this from its base, as in the map window. */
    private static final double RELOCATE_KM = SafetyPolicy.DEFAULT_SERVICE_RADIUS_KM * 0.6;
    private static final long SEED = 42;
    private static final long MAX_SECONDS = 20_000;

    private final AppContext app;
    private final MessageReader reader;
    private final ActionLog log;

    private SimulationRig rig;
    private Incident incident;
    /** The plan waiting for approval, or null. */
    private MissionPlan plan;
    /** The planner's own decision, before any change by the user. */
    private ResponseDecision firstDecision;
    private MissionReport report;
    private Debrief debrief;
    /** Makes the incident for a new mission that was offered after a finished one, or null. */
    private Supplier<Incident> offer;
    /** The incident of that offered mission, so that further corrections add up; null without an offer. */
    private Incident offered;
    /** The changes the user made to the plan of this incident, so that a corrected plan can have them too. */
    private PlanChange wishes = PlanChange.NONE;
    /** A time limit that was too short to launch with, until the user says whether to use it. */
    private OptionalDouble heldLimit = OptionalDouble.empty();
    /** True while a plan made in this same message is being launched: it has not been shown yet. */
    private boolean planNotShown;
    /** The message being answered, for the words that only matter after a held time limit. */
    private String message = "";
    /** Which details of an incident are estimates. An incident that is not in here has none. */
    private final Map<Incident, Basis> bases = new IdentityHashMap<>();

    /** @param app supplies the AI, the planner and the incident store; the caller closes it */
    public RescueSession(AppContext app) {
        this(app, ActionLog.NONE);
    }

    /** @param log gets told about every action */
    RescueSession(AppContext app, ActionLog log) {
        this.app = Objects.requireNonNull(app, "app");
        this.log = Objects.requireNonNull(log, "log");
        this.reader = new MessageReader(app.llm());
    }

    /** Answers one message. Requests that cannot be followed get an explanation, not an exception. */
    public String answer(String message) {
        this.message = Objects.requireNonNull(message, "message");
        Request request = reader.read(message, situation());
        return respond(request, message);
    }

    private String respond(Request request, String message) {
        List<String> parts = new ArrayList<>();
        if (request.kind() == Kind.CORRECTION) {
            parts.addAll(request.problems());
            parts.add(correct(request, message));
            parts.removeIf(String::isEmpty);
            if (!request.topics().isEmpty()) {
                String reply = AnswerWriter.answerTo(request.topics(), message, facts());
                if (parts.stream().noneMatch(p -> p.contains(reply))) {
                    parts.add(reply);
                }
            }
            return String.join("\n\n", parts);
        }
        if (!request.topics().isEmpty() && request.kind() != Kind.QUESTION) {
            parts.add(AnswerWriter.answerTo(request.topics(), message, facts()));
        }
        parts.addAll(request.problems());
        parts.add(switch (request.kind()) {
            case REPORT -> newReport(request);
            case CORRECTION -> throw new IllegalStateException("handled above");
            case INSTRUCTION -> instruction(request);
            case PLAN -> planAgain();
            case CANCEL -> cancel(false);
            case ABORT -> cancel(true);
            case HOLD -> offer != null ? declineOffer() : plan == null ? noPlan() : "Nothing has been launched. " + AnswerWriter.HOW_TO_GO_ON;
            case UNSURE_APPROVAL -> plan == null ? noPlan()
                    : "It sounds like you agree with the plan, but I only launch when it is clear. " + AnswerWriter.HOW_TO_GO_ON;
            case QUESTION -> AnswerWriter.answerTo(request.topics(), message, facts()) + reminder();
            case OTHER -> AnswerWriter.WHAT_I_DO + reminder();
            case UNCLEAR -> AnswerWriter.unclear(request.aiFailed(), incident != null) + reminder();
        });
        parts.removeIf(String::isBlank);
        return String.join("\n\n", parts);
    }

    // ---- reports -------------------------------------------------------------------------------

    private String newReport(Request request) {
        List<String> tasks = TaskReports.parse(request.report());
        if (tasks.isEmpty()) {
            return AnswerWriter.WHAT_I_DO + reminder();
        }
        TaskReports.Submission result = log.record("check_report", Map.of("report", tasks.get(0)),
                () -> TaskReports.submit(app.intelligence(), app.repository(), tasks.get(0), app.clock().instant()), RescueSession::facts);
        result.incident().ifPresent(i -> bases.putIfAbsent(i, Basis.of(tasks.get(0), i, result.peopleBeforeLimit())));
        String others = tasks.size() == 1 ? ""
                : "\n\nYour message held " + tasks.size() + " reports. I work on one incident at a time, so I only handled the first. Please send the others one by one.";
        String answer = switch (result.status()) {
            case VERIFIED -> {
                Incident next = result.incident().orElseThrow();
                if (report != null && plan == null && incident.state() == IncidentState.COMPLETED && isSameEvent(next, incident)) {
                    yield offerNewMission(next, () -> next);
                }
                yield putAsidePlan(next) + AnswerWriter.verified(next, basisOf(next)) + "\n\n" + planFor(next, request, PlanChange.NONE);
            }
            case DUPLICATE -> duplicate(result, tasks.get(0), request);
            case REJECTED -> AnswerWriter.rejected(result.reason()) + otherPlan();
            case FAILED -> AnswerWriter.COULD_NOT_CHECK + otherPlan();
        };
        return answer + others;
    }

    private String duplicate(TaskReports.Submission result, String text, Request request) {
        Optional<Incident> known = sameEvent(result.incident().orElse(null));
        if (known.isEmpty()) {
            return "This report was already handled, and its mission is finished. Nothing new was planned." + otherPlan();
        }
        Incident first = known.get();
        Incident resent = result.incident().orElseThrow();
        Basis before = basisOf(first);
        Basis now = basisOf(resent);
        Basis basis = new Basis(before.peopleStated() || now.peopleStated(), before.severityStated() || now.severityStated(),
                now.peopleStated() ? now.people() : before.people());
        Details details = new Details(
                now.peopleStated() ? resent.estimatedPeople() : first.estimatedPeople(), first.type(),
                now.severityStated() ? resent.severity() : first.severity(),
                Correction.statesCoordinates(text) ? resent.area().center() : first.area().center(), Optional.empty());
        String intro = "This is about the same event as \"" + AnswerWriter.title(first) + "\", which I already know about. ";
        if (details.differsFrom(first) || basis.peopleIn(details.people()) != before.peopleIn(first)) {
            return intro + apply(first, details, request, basis);
        }
        bases.put(first, basis);
        if (first == offered) {
            return offerNewMission(first, offer);
        }
        intro += "It gives no new number of people, severity or coordinates, so I kept the details I had.\n\n";
        if (first == incident && plan != null) {
            return intro + (request.change().isEmpty() && !request.launch() && request.stopAfterMinutes().isEmpty()
                    ? AnswerWriter.plan(plan, firstDecision, coverage(), basisOf(incident)) : instruction(request));
        }
        return putAsidePlan(first) + intro + planFor(first, request, first == incident ? wishes : PlanChange.NONE);
    }

    /** The unfinished incident that a duplicate report is about. */
    private Optional<Incident> sameEvent(Incident duplicate) {
        if (duplicate == null) {
            return Optional.empty();
        }
        return app.repository().findActive().stream()
                .filter(i -> isSameEvent(i, duplicate))
                .min(Comparator.comparingDouble(i -> distanceKm(i, duplicate)));
    }

    /** The same rule that decides whether a report is a duplicate. */
    private static boolean isSameEvent(Incident a, Incident b) {
        return a.type() == b.type() && distanceKm(a, b) <= IntelligenceService.Settings.defaults().duplicateDistanceKm();
    }

    private static double distanceKm(Incident a, Incident b) {
        return a.area().center().distanceKmTo(b.area().center());
    }

    /** Drops the waiting plan of another incident, because the conversation moves on to {@code next}. */
    private String putAsidePlan(Incident next) {
        if (plan == null || plan.incident() == next) {
            return "";
        }
        String title = AnswerWriter.title(plan.incident());
        cancelPlan();
        plan = null;
        return "I cancelled the plan for \"" + title + "\", which was never launched, and switched to the new report.\n\n";
    }

    // ---- corrections ---------------------------------------------------------------------------

    /** The facts of an incident that can be corrected. {@code place} is the new place in words, if one was given. */
    record Details(int people, IncidentType type, Severity severity, GeoPoint center, Optional<String> place) {

        boolean differsFrom(Incident old) {
            return people != old.estimatedPeople() || type != old.type() || severity != old.severity() || movedFrom(old);
        }

        boolean movedFrom(Incident old) {
            return center.distanceKmTo(old.area().center()) > 0.01;
        }
    }

    /** Corrects the current incident and plans it again, or offers a new mission if this one is over. Never launches. */
    private String correct(Request request, String message) {
        Incident known = offered != null ? offered : incident;
        Correction c = request.correction();
        List<String> notes = new ArrayList<>();
        Basis before = basisOf(known);
        int people = c.people().map(n -> c.morePeople() ? before.peopleIn(known) + n : n).orElse(known.estimatedPeople());
        boolean newNumber = c.people().isPresent() && people >= 1;
        Basis basis = new Basis(before.peopleStated() || newNumber && !c.morePeople(), before.severityStated() || c.severity().isPresent(),
                !newNumber ? before.people() : people > Assessment.MAX_PEOPLE ? people : 0);
        if (people < 1) {
            notes.add("If nobody is in danger any more, there is nobody to rescue. Say \"cancel\" to drop the plan. I kept the number of people as it was.");
            people = known.estimatedPeople();
        } else if (people > Assessment.MAX_PEOPLE) {
            people = Assessment.MAX_PEOPLE; // the basis keeps the number that was given, so every answer can name it
        }
        GeoPoint center = c.point().orElse(known.area().center());
        Optional<String> place = c.place().filter(p -> c.point().isPresent() || !AnswerWriter.mentions(known, p));
        if (place.isPresent() && c.point().isEmpty()) {
            Optional<GeoPoint> found = reader.locate(place.get(), center);
            if (found.isPresent()) {
                center = found.get();
            } else {
                notes.add("I couldn't find out where \"" + place.get() + "\" is, so I kept the location as it was. "
                        + "Please give the coordinates, for example \"the location is 51.1784, -115.5708\".");
            }
        }
        Details details = new Details(people, c.type().orElse(known.type()), c.severity().orElse(known.severity()), center, place);
        boolean elsewhere = center.distanceKmTo(known.area().center()) > IntelligenceService.Settings.defaults().duplicateDistanceKm();
        if (!request.report().isEmpty() && details.type() != known.type() && elsewhere) {
            return respond(MessageReader.report(message), message); // another kind of incident at another place is not a correction
        }
        if (!details.differsFrom(known) && basis.peopleIn(details.people()) == before.peopleIn(known)) {
            bases.put(known, basis); // a number that was an estimate may have been confirmed
            if (notes.isEmpty() && request.problems().isEmpty()) {
                notes.add("The details you sent match the ones I already have, so nothing changed about the incident.");
                Request rest = MessageReader.followUp(message);
                return String.join("\n\n", notes) + (rest.kind() == Kind.UNCLEAR ? reminder() : "\n\n" + respond(rest, message));
            }
            if (!request.change().isEmpty()) {
                notes.add(instruction(request.withoutLaunch()));
            }
            if (request.launch()) {
                notes.add("I did not launch, because I couldn't use everything in your message.");
            }
            if (request.change().isEmpty()) {
                notes.add(reminder().strip());
            }
            notes.removeIf(String::isEmpty);
            return String.join("\n\n", notes);
        }
        notes.add(apply(known, details, request, basis));
        return String.join("\n\n", notes);
    }

    /** @param basis where the corrected details come from */
    private String apply(Incident old, Details details, Request request, Basis basis) {
        Incident corrected = corrected(old, basisOf(old), details, basis.peopleIn(details.people()));
        bases.put(corrected, basis);
        if (plan == null && report != null && (old == incident || old == offered)) {
            Incident finished = incident;
            wishes = wishes.plus(request.change());
            return offerNewMission(corrected, () -> {
                if (old != finished && old.isActive()) {
                    old.id().ifPresent(app.repository()::deleteById);
                }
                return replace(finished, corrected);
            });
        }
        List<String> changes = AnswerWriter.differences(old, basisOf(old), corrected, basis);
        PlanChange earlier = old == incident ? wishes : PlanChange.NONE;
        StringBuilder text = new StringBuilder(old == incident ? "" : putAsidePlan(old));
        replace(old, corrected);
        text.append("I updated the incident: ").append(String.join(", ", changes)).append(". That calls for a new plan, which goes through the same safety checks.");
        text.append("\n\n").append(planFor(corrected, request.withoutLaunch(), earlier));
        if (request.launch()) {
            text.append("\n\nI did not launch, because the details of the incident changed. Please look at the new plan first.");
        }
        return text.toString();
    }

    /** @param people the number of people as it was given, also above the limit */
    private static Incident corrected(Incident old, Basis known, Details details, int people) {
        return Incident.builder(details.type(), AnswerWriter.correctedTitle(old, known, details, people), new GeoArea(details.center(), old.area().radiusKm()))
                .summary(AnswerWriter.correctedSummary(old, known, details, people))
                .severity(details.severity())
                .estimatedPeople(details.people())
                .reportedAt(old.reportedAt())
                .build();
    }

    /** Stores the corrected incident. An unfinished old one is removed; a finished one stays as a record of its mission. */
    private Incident replace(Incident old, Incident corrected) {
        if (plan != null && plan.incident() == old) {
            cancelPlan();
            plan = null;
        }
        if (old.isActive()) {
            old.id().ifPresent(app.repository()::deleteById);
        }
        corrected.verify();
        return app.repository().save(corrected);
    }

    /** The mission is over and cannot be changed, so a new one with the corrected details is offered. */
    private String offerNewMission(Incident next, Supplier<Incident> stored) {
        offer = stored;
        offered = next;
        String changes = AnswerWriter.newDetails(incident, basisOf(incident), next, basisOf(next));
        return "The mission for \"" + AnswerWriter.title(incident) + "\" already finished, so I can't change it any more. " + AnswerWriter.outcome(report)
                + "\n\nI can plan a new mission" + changes
                + (wishes.isEmpty() ? "" : (changes.isEmpty() ? " with " : ", and with ") + "your changes to the plan: " + wishes.describe())
                + ". " + String.join(" ", basisOf(next).notes(next)) + (basisOf(next).notes(next).isEmpty() ? "" : " ") + "It would be a separate simulation that starts from the beginning. Say \"make a new plan\" if you want it. "
                + "I'll show you the plan first, and launch nothing until you approve.";
    }

    private String acceptOffer(Request request) {
        Incident next = offer.get();
        return AnswerWriter.newMission(next, basisOf(next)) + "\n\n" + planFor(next, request.withoutLaunch(), wishes);
    }

    private String declineOffer() {
        offer = null;
        offered = null;
        return "All right, I won't plan a new mission.";
    }

    // ---- planning ------------------------------------------------------------------------------

    /**
     * Plans a verified incident, applies what the user asked for in the same message, and launches if told to.
     *
     * @param earlier changes the user made to an earlier plan for this incident, which are applied again first
     */
    private String planFor(Incident next, Request request, PlanChange earlier) {
        heldLimit = OptionalDouble.empty();
        offer = null;
        offered = null;
        wishes = PlanChange.NONE;
        if (next != incident) {
            report = null;
            debrief = null;
        }
        incident = next;
        String moved;
        try {
            moved = placeFleet(next);
            plan = log.record("make_plan", facts(next), () -> rig.control().plan(next), RescueSession::facts);
        } catch (PlanningException | IllegalArgumentException e) {
            // IllegalArgumentException: the map has no room for the search area, for example at a pole.
            wishes = earlier.plus(request.change());
            return "I could not make a plan for this incident. "
                    + (e instanceof PlanningException ? AnswerWriter.plain(e.getMessage()) : "The fleet cannot work at this place on the map.")
                    + (wishes.isEmpty() ? "" : " I'll use your changes (" + wishes.describe() + ") when there is a plan.");
        }
        firstDecision = plan.decision();
        if (!earlier.isEmpty()) {
            moved += applyAgain(earlier) + "\n\n";
        }
        if (request.change().isEmpty() && !request.launch() && request.stopAfterMinutes().isEmpty()) {
            return moved + AnswerWriter.plan(plan, firstDecision, coverage(), basisOf(incident));
        }
        planNotShown = true;
        String answer;
        try {
            answer = moved + instruction(request);
        } finally {
            planNotShown = false;
        }
        // After a launch in the same message the plan was never shown, so say here who made it.
        return plan == null && AnswerWriter.plannedByRules(firstDecision) ? answer + "\n" + AnswerWriter.PLANNED_BY_RULES : answer;
    }

    /**
     * Applies earlier changes to a new plan, one by one and through the same checks as any change, so that one
     * that no longer fits does not stop the others.
     *
     * @return which changes were kept, and why the others were not
     */
    private String applyAgain(PlanChange earlier) {
        MissionPlan fresh = plan;
        PlanChange kept = PlanChange.NONE;
        List<String> problems = new ArrayList<>();
        for (PlanChange one : earlier.parts()) {
            MissionPlan before = plan;
            Target target = target(one);
            if (target.matches(before.decision())) {
                kept = kept.plus(one);
                continue;
            }
            try {
                plan = revise(before, target);
            } catch (PlanningException e) {
                problems.add("I couldn't keep " + one.describe() + ". " + AnswerWriter.plain(e.getMessage()));
                continue;
            }
            List<String> why = plan.notes().stream().filter(note -> !before.notes().contains(note)).map(AnswerWriter::plain).toList();
            if (target.matches(plan.decision())) {
                kept = kept.plus(one);
            } else if (one.units().isEmpty()) {
                kept = kept.plus(one);
                if (!earlier.units().containsKey(PlanChange.UnitKind.DRONE)) {
                    problems.addAll(why); // the pattern itself fits, but it needs another number of drones
                }
            } else {
                PlanChange got = one.settled(plan.decision(), false);
                problems.add("I couldn't keep " + one.describe() + ", so the new plan has " + got.describe() + ". " + String.join(" ", why));
                wishes = wishes.plus(got);
            }
        }
        ResponseDecision end = plan.decision();
        plan = new Target(end.drones(), end.helicopters(), end.robodogs(), end.strategy()).matches(fresh.decision()) ? fresh
                : rig.control().revise(fresh, end.drones(), end.strategy(), end.helicopters(), end.robodogs());
        wishes = wishes.plus(kept);
        return ((kept.isEmpty() ? "" : "I kept your earlier changes: " + kept.describe() + ". ") + String.join(" ", problems)).strip();
    }

    /** The plan that a change asks for. */
    private record Target(int drones, int helicopters, int robodogs, SearchStrategy pattern) {

        boolean matches(ResponseDecision d) {
            return drones == d.drones() && helicopters == d.helicopters() && robodogs == d.robodogs() && pattern.name().equals(d.strategy().name());
        }
    }

    private MissionPlan revise(MissionPlan before, Target target) {
        Map<String, Object> wanted = new LinkedHashMap<>();
        wanted.put("drones", target.drones());
        wanted.put("helicopters", target.helicopters());
        wanted.put("robodogs", target.robodogs());
        wanted.put("pattern", target.pattern().name());
        return log.record("change_plan", wanted,
                () -> rig.control().revise(before, target.drones(), target.pattern(), target.helicopters(), target.robodogs()), RescueSession::facts);
    }

    private Target target(PlanChange change) {
        ResponseDecision now = plan.decision();
        PlanningContext ready = rig.control().availability(incident);
        return new Target(change.drones(now, ready), change.helicopters(now, ready), change.robodogs(now, ready), change.pattern().orElse(now.strategy()));
    }

    /** Puts a fresh fleet 30 km south of the first incident, and moves it when a later one is too far away. */
    private String placeFleet(Incident near) {
        double distance = rig == null ? 0 : rig.depot().distanceKmTo(near.area().center());
        if (rig != null && distance <= RELOCATE_KM) {
            return "";
        }
        boolean moving = rig != null;
        rig = SimulationRig.create(app, FleetLayout.DEFAULT, near.area().center().offsetByKm(-DEPOT_KM, 0), SEED);
        return moving ? String.format(java.util.Locale.ROOT,
                "This place is %.0f km from the fleet's base, so I moved the fleet to a base %.0f km south of the incident.%n%n", distance, DEPOT_KM) : "";
    }

    private String planAgain() {
        if (offer != null) {
            return acceptOffer(Request.of(Kind.PLAN));
        }
        if (plan != null) {
            return AnswerWriter.plan(plan, firstDecision, coverage(), basisOf(incident));
        }
        if (incident == null || incident.state() != IncidentState.VERIFIED) {
            return noPlan();
        }
        return planFor(incident, Request.of(Kind.PLAN), wishes);
    }

    // ---- changing and launching ----------------------------------------------------------------

    private String instruction(Request request) {
        if (plan == null) {
            if (offer != null) {
                return acceptOffer(request);
            }
            if (incident == null || incident.state() != IncidentState.VERIFIED) {
                return (request.stopAfterMinutes().isPresent() ? "I can't use your time limit, because there is no plan to launch. " : "") + noPlan();
            }
            // The earlier plan was dropped or stopped. A new plan is always shown before it can be launched.
            return "There was no plan waiting, so I made a new one.\n\n"
                    + planFor(incident, request.withoutLaunch(), wishes);
        }
        List<String> parts = new ArrayList<>();
        boolean exact = true;
        if (!request.change().isEmpty()) {
            exact = change(request.change(), parts);
        }
        if (request.launch() && exact) {
            Optional<String> held = holdForTimeLimit(request.stopAfterMinutes());
            if (held.isPresent()) {
                if (planNotShown) {
                    parts.add(AnswerWriter.plan(plan, firstDecision, coverage(), basisOf(incident))
                            .replace("Nothing has been launched yet. " + AnswerWriter.HOW_TO_GO_ON, "").strip());
                }
                parts.add(held.get());
                return String.join("\n\n", parts);
            }
            OptionalDouble limit = request.stopAfterMinutes().isPresent() || !ANYWAY.matcher(message).find() ? request.stopAfterMinutes() : heldLimit;
            heldLimit = OptionalDouble.empty();
            parts.add(launch(limit));
            return String.join("\n\n", parts);
        }
        parts.add(AnswerWriter.plan(plan, firstDecision, coverage(), basisOf(incident)));
        if (request.launch()) {
            parts.add("I did not launch, because the plan is not exactly what you asked for.");
        } else if (request.stopAfterMinutes().isPresent()) {
            parts.add("To use your time limit, reply \"launch, but stop after "
                    + AnswerWriter.minutes(request.stopAfterMinutes().getAsDouble()) + "\".");
        }
        return String.join("\n\n", parts);
    }

    private static final java.util.regex.Pattern ANYWAY = java.util.regex.Pattern.compile(
            "(?i)\\banyway\\b|\\banyhow\\b|\\bkeep (?:the|this|that|my) (?:time )?limit\\b|\\bwith (?:the|this|that|my) (?:same )?(?:time )?limit\\b");
    private static final java.util.regex.Pattern NO_LIMIT = java.util.regex.Pattern.compile("(?i)\\b(?:without|no) (?:a |any |the )?(?:time[ -]?)?limit\\b");

    /**
     * Holds a launch whose time limit would end the search before the units even reach the area, or a launch
     * that does not say what to do with such a limit given before.
     *
     * @return what to say instead of launching, or empty to launch
     */
    private Optional<String> holdForTimeLimit(OptionalDouble limit) {
        double travel = AnswerWriter.travelMinutes(plan);
        boolean anyway = ANYWAY.matcher(message).find();
        if (limit.isPresent() && limit.getAsDouble() < travel && !anyway) {
            heldLimit = limit;
            return Optional.of(String.format(java.util.Locale.ROOT,
                    "Your time limit of %s is shorter than the about %.0f minutes the rover needs to bring the drones and robodogs to the area, "
                            + "so the search would end before it starts. I did not launch, and the plan is still waiting.%n%n"
                            + "Say \"launch anyway\" to launch with the limit of %s, or give a longer limit, for example \"launch, but stop after %.0f minutes\".",
                    AnswerWriter.minutes(limit.getAsDouble()), travel, AnswerWriter.minutes(limit.getAsDouble()), Math.ceil((travel + 60) / 30) * 30));
        }
        if (limit.isEmpty() && heldLimit.isPresent() && !anyway && !NO_LIMIT.matcher(message).find()) {
            return Optional.of("Earlier you gave a time limit of " + AnswerWriter.minutes(heldLimit.getAsDouble())
                    + ", which is shorter than the way to the area. I did not launch. Say \"launch anyway\" to use that limit, "
                    + "\"launch without a limit\", or give a longer limit.");
        }
        return Optional.empty();
    }

    /** Applies a change through the same checks as any plan. @return true if the plan is now exactly what was asked */
    private boolean change(PlanChange change, List<String> answer) {
        ResponseDecision now = plan.decision();
        Target target = target(change);
        if (target.matches(now)) {
            answer.add("The plan already fits what you asked for, so nothing changed.");
            wishes = wishes.plus(change.settled(now, true));
            return true;
        }
        MissionPlan before = plan;
        try {
            plan = revise(before, target);
        } catch (PlanningException e) {
            answer.add("I can't make that change. " + AnswerWriter.plain(e.getMessage()) + " The plan stays as it was.");
            return false;
        }
        ResponseDecision result = plan.decision();
        boolean exact = target.matches(result);
        if (!exact) {
            // Record what the plan really got, not what was asked for, so the debrief and later answers are true.
            plan = rig.control().revise(before, result.drones(), result.strategy(), result.helicopters(), result.robodogs()).withNotes(plan.notes());
        }
        wishes = wishes.plus(change.settled(result, exact));
        answer.add(AnswerWriter.changed(now, result, exact));
        return exact;
    }

    private String launch(OptionalDouble stopAfterMinutes) {
        Map<String, Object> order = facts(plan);
        stopAfterMinutes.ifPresent(minutes -> order.put("stop_after_minutes", minutes));
        Flight flight;
        try {
            flight = log.record("launch_mission", order, () -> fly(stopAfterMinutes), f -> facts(f.report()));
        } catch (MissionException e) {
            return "I could not launch the mission. " + AnswerWriter.plain(e.getMessage());
        }
        plan = null;
        report = withTrueNumbers(flight.report());
        debrief = app.debriefer().debrief(report);
        return AnswerWriter.result(report, debrief, stopAfterMinutes, flight.stopped(), basisOf(incident));
    }

    /** The same report, without calling an estimate or a number that was cut to the limit the reported one. */
    private MissionReport withTrueNumbers(MissionReport r) {
        List<String> notes = r.notes().stream().map(note -> AnswerWriter.coverageNote(note, r.incident(), basisOf(r.incident()))).toList();
        return new MissionReport(r.incident(), r.status(), r.people(), r.rescued(), r.foundNotRescued(), r.notFound(), r.ticks(), r.seconds(), notes,
                r.drones(), r.robodogs(), r.helicopters(), r.operatorChange(), r.minDrones(), r.maxDrones(), r.maxHelicopters(), r.maxRobodogs());
    }

    /** @param stopped true if the mission was still going on when the user's time limit was reached */
    private record Flight(MissionReport report, boolean stopped) {}

    /** Simulates the mission until every unit is back. */
    private Flight fly(OptionalDouble stopAfterMinutes) {
        MissionControl control = rig.control();
        Mission mission = control.launch(plan);
        boolean stopped = false;
        if (stopAfterMinutes.isPresent()) {
            control.runUntilSettled(Math.min(MAX_SECONDS, Math.round(stopAfterMinutes.getAsDouble() * 60)));
            if (!mission.isFinished()) {
                stopped = true;
                abort(mission, com.fleetops.debrief.Debrief.timeLimitReason(stopAfterMinutes.getAsDouble()));
            }
        }
        control.runUntilSettled(MAX_SECONDS);
        if (!mission.isFinished()) {
            abort(mission, "the mission took too long");
            control.runUntilSettled(MAX_SECONDS);
        }
        return new Flight(mission.report().orElseThrow(() -> new IllegalStateException("The mission did not end")), stopped);
    }

    private void abort(Mission mission, String reason) {
        log.record("abort_mission", Map.of("reason", reason), () -> {
            rig.control().abort(mission, reason);
            return mission;
        }, aborted -> Map.of("status", "stopped, the units are returning to base"));
    }

    // ---- cancelling ----------------------------------------------------------------------------

    private String cancel(boolean abort) {
        if (offer != null) {
            return declineOffer();
        }
        if (plan == null) {
            return report == null ? noPlan()
                    : "The mission is already over, so there is nothing left to " + (abort ? "stop" : "cancel") + ". "
                            + AnswerWriter.outcome(report);
        }
        cancelPlan();
        plan = null;
        boolean hadChanges = !wishes.isEmpty();
        wishes = PlanChange.NONE;
        return (abort ? "No mission was running yet, so I cancelled the plan instead. " : "I cancelled the plan. ")
                + (hadChanges ? "The changes you made to it are dropped too. " : "") + "Nothing was launched. \"" + AnswerWriter.title(incident) + "\" still needs help: say \"make a new plan\" to plan it again, or send another report.";
    }

    /** Drops the waiting plan. */
    private void cancelPlan() {
        heldLimit = OptionalDouble.empty();
        MissionPlan dropped = plan;
        log.record("cancel_plan", Map.of("incident", dropped.incident().title()), () -> {
            rig.control().cancelPlan(dropped);
            return dropped.incident();
        }, incident -> Map.of("status", "cancelled", "incident_state", incident.state().name()));
    }

    // ---- what the action log gets ---------------------------------------------------------------

    private static Map<String, Object> facts(TaskReports.Submission checked) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("status", checked.status().name());
        // After a failure the reason is a technical message of the AI service, which belongs in the program's own log.
        if (checked.status() != TaskReports.Submission.Status.FAILED) {
            facts.put("reason", checked.reason());
        }
        checked.incident().ifPresent(i -> facts.put("incident", facts(i)));
        return facts;
    }

    private static Map<String, Object> facts(Incident i) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("title", i.title());
        facts.put("type", i.type().keyword());
        facts.put("severity", AnswerWriter.word(i.severity()));
        facts.put("people", i.estimatedPeople());
        facts.put("latitude", i.area().center().lat());
        facts.put("longitude", i.area().center().lon());
        facts.put("radius_km", i.area().radiusKm());
        return facts;
    }

    private static Map<String, Object> facts(MissionPlan p) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("incident", p.incident().title());
        facts.put("drones", p.decision().drones());
        facts.put("helicopters", p.decision().helicopters());
        facts.put("robodogs", p.decision().robodogs());
        facts.put("pattern", p.decision().strategy().name());
        facts.put("planned_by", p.decision().plannedBy());
        facts.put("notes", p.notes());
        return facts;
    }

    private static Map<String, Object> facts(MissionReport r) {
        Map<String, Object> facts = new LinkedHashMap<>();
        facts.put("status", r.status().name());
        facts.put("people", r.people());
        facts.put("rescued", r.rescued());
        facts.put("found_not_rescued", r.foundNotRescued());
        facts.put("not_found", r.notFound());
        facts.put("simulated_minutes", Math.round(r.seconds() / 60));
        return facts;
    }

    // ---- where the conversation stands ---------------------------------------------------------

    private String noPlan() {
        if (incident == null) {
            return "There is no incident yet. " + AnswerWriter.WHAT_I_NEED;
        }
        if (incident.state() == IncidentState.COMPLETED) {
            String done = "The mission for \"" + AnswerWriter.title(incident) + "\" already finished, so it can't be launched, changed or stopped again.";
            return report == null ? done + " Send a new report to plan another rescue."
                    : done + " " + AnswerWriter.outcome(report) + "\n\nYou can ask me about the result, correct a detail of the incident to have a new mission offered, "
                            + "or send a new report to plan another rescue.";
        }
        return "There is no plan waiting. Say \"make a new plan\" to plan \"" + AnswerWriter.title(incident) + "\" again, or send another report.";
    }

    private String reminder() {
        return plan == null ? "" : "\n\nThe plan is still waiting. " + AnswerWriter.HOW_TO_GO_ON;
    }

    /** Like {@link #reminder()}, but names the incident, because the user has just written about another one. */
    private String otherPlan() {
        return plan == null ? "" : "\n\nThe plan for \"" + AnswerWriter.title(plan.incident()) + "\" is still waiting. " + AnswerWriter.HOW_TO_GO_ON;
    }

    private String situation() {
        if (incident == null) {
            return "";
        }
        String facts = "a " + incident.type().keyword() + " with " + AnswerWriter.people(incident.estimatedPeople()) + " in danger and " + AnswerWriter.word(incident.severity()) + " severity was reported; ";
        if (plan != null) {
            ResponseDecision d = plan.decision();
            return facts + "a plan is waiting for approval, with " + d.drones() + " drones, " + d.helicopters() + " helicopters, "
                    + d.robodogs() + " robodogs and the " + d.strategy().name() + " pattern.";
        }
        return facts + (offer != null ? "the mission is over and a new one was offered." : report != null ? "the mission is over." : "the incident has no plan.");
    }

    /** The units that are sent, so that tests can run their batteries down. */
    Fleet fleet() {
        return rig.fleet();
    }

    private Basis basisOf(Incident i) {
        return bases.getOrDefault(i, Basis.STATED);
    }

    private int coverage() {
        return rig.control().simulatedPeople(incident);
    }

    private AnswerWriter.Facts facts() {
        return new AnswerWriter.Facts(incident, plan, firstDecision, report, debrief, rig == null ? null : rig.control().availability(incident), basisOf(incident));
    }
}
