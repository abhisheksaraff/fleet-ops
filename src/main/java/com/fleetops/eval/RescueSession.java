package com.fleetops.eval;

import com.fleetops.app.AppContext;
import com.fleetops.app.FleetLayout;
import com.fleetops.app.SimulationRig;
import com.fleetops.debrief.Debrief;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.eval.Request.Kind;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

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

    private SimulationRig rig;
    private Incident incident;
    /** The plan waiting for approval, or null. */
    private MissionPlan plan;
    /** The planner's own decision, before any change by the user. */
    private ResponseDecision firstDecision;
    private MissionReport report;
    private Debrief debrief;

    /** @param app supplies the AI, the planner and the incident store; the caller closes it */
    public RescueSession(AppContext app) {
        this.app = Objects.requireNonNull(app, "app");
        this.reader = new MessageReader(app.llm());
    }

    /** Answers one message. Requests that cannot be followed get an explanation, not an exception. */
    public String answer(String message) {
        Request request = reader.read(Objects.requireNonNull(message, "message"), situation());
        List<String> parts = new ArrayList<>();
        if (!request.topics().isEmpty() && request.kind() != Kind.QUESTION) {
            parts.add(AnswerWriter.answerTo(request.topics(), message, facts()));
        }
        parts.addAll(request.problems());
        parts.add(switch (request.kind()) {
            case REPORT -> newReport(request);
            case INSTRUCTION -> instruction(request);
            case PLAN -> planAgain();
            case CANCEL -> cancel(false);
            case ABORT -> cancel(true);
            case HOLD -> plan == null ? noPlan() : "Nothing has been launched. " + AnswerWriter.HOW_TO_GO_ON;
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
        TaskReports.Submission result = TaskReports.submit(app.intelligence(), app.repository(), tasks.get(0), app.clock().instant());
        String others = tasks.size() == 1 ? ""
                : "\n\nYour message held " + tasks.size() + " reports. I work on one incident at a time, so I only handled the first. Please send the others one by one.";
        String answer = switch (result.status()) {
            case VERIFIED -> {
                Incident next = result.incident().orElseThrow();
                yield putAsidePlan(next) + AnswerWriter.verified(next) + "\n\n" + planFor(next, request);
            }
            case DUPLICATE -> duplicate(result, request);
            case REJECTED -> AnswerWriter.rejected(result.reason()) + otherPlan();
            case FAILED -> AnswerWriter.COULD_NOT_CHECK + otherPlan();
        };
        return answer + others;
    }

    private String duplicate(TaskReports.Submission result, Request request) {
        Optional<Incident> known = sameEvent(result.incident().orElse(null));
        if (known.isEmpty()) {
            return "This report was already handled, and its mission is finished. Nothing new was planned." + otherPlan();
        }
        Incident first = known.get();
        String intro = "This looks like the same event as \"" + AnswerWriter.title(first) + "\", which I already know about. "
                + "I kept the details from the first report (" + AnswerWriter.people(first.estimatedPeople()) + " at risk).\n\n";
        if (first == incident && plan != null) {
            return intro + (request.change().isEmpty() && !request.launch() && request.stopAfterMinutes().isEmpty()
                    ? AnswerWriter.plan(plan, firstDecision, coverage()) : instruction(request));
        }
        return putAsidePlan(first) + intro + planFor(first, request);
    }

    /** The unfinished incident that a duplicate report is about. */
    private Optional<Incident> sameEvent(Incident duplicate) {
        if (duplicate == null) {
            return Optional.empty();
        }
        return app.repository().findActive().stream()
                .filter(i -> i.type() == duplicate.type())
                .filter(i -> distanceKm(i, duplicate) <= IntelligenceService.Settings.defaults().duplicateDistanceKm())
                .min(Comparator.comparingDouble(i -> distanceKm(i, duplicate)));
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
        rig.control().cancelPlan(plan);
        plan = null;
        return "I cancelled the plan for \"" + title + "\", which was never launched, and switched to the new report.\n\n";
    }

    // ---- planning ------------------------------------------------------------------------------

    /** Plans a verified incident, applies what the user asked for in the same message, and launches if told to. */
    private String planFor(Incident next, Request request) {
        if (next != incident) {
            report = null;
            debrief = null;
        }
        incident = next;
        String moved;
        try {
            moved = placeFleet(next);
            plan = rig.control().plan(next);
        } catch (PlanningException | IllegalArgumentException e) {
            // IllegalArgumentException: the map has no room for the search area, for example at a pole.
            return "I could not make a plan for this incident. "
                    + (e instanceof PlanningException ? AnswerWriter.plain(e.getMessage()) : "The fleet cannot work at this place on the map.");
        }
        firstDecision = plan.decision();
        if (request.change().isEmpty() && !request.launch() && request.stopAfterMinutes().isEmpty()) {
            return moved + AnswerWriter.plan(plan, firstDecision, coverage());
        }
        return moved + instruction(request);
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
        if (plan != null) {
            return AnswerWriter.plan(plan, firstDecision, coverage());
        }
        if (incident == null || incident.state() != IncidentState.VERIFIED) {
            return noPlan();
        }
        return planFor(incident, Request.of(Kind.PLAN));
    }

    // ---- changing and launching ----------------------------------------------------------------

    private String instruction(Request request) {
        if (plan == null) {
            if (incident == null || incident.state() != IncidentState.VERIFIED) {
                return noPlan();
            }
            // The earlier plan was dropped or stopped. A new plan is always shown before it can be launched.
            return "There was no plan waiting, so I made a new one.\n\n"
                    + planFor(incident, new Request(Kind.INSTRUCTION, "", request.change(), false, OptionalDouble.empty(), request.topics(), List.of(), false));
        }
        List<String> parts = new ArrayList<>();
        boolean exact = true;
        if (!request.change().isEmpty()) {
            exact = change(request.change(), parts);
        }
        if (request.launch() && exact) {
            parts.add(launch(request.stopAfterMinutes()));
            return String.join("\n\n", parts);
        }
        parts.add(AnswerWriter.plan(plan, firstDecision, coverage()));
        if (request.launch()) {
            parts.add("I did not launch, because the plan is not exactly what you asked for.");
        } else if (request.stopAfterMinutes().isPresent()) {
            parts.add("To use your time limit, reply \"launch, but stop after "
                    + AnswerWriter.minutes(request.stopAfterMinutes().getAsDouble()) + "\".");
        }
        return String.join("\n\n", parts);
    }

    /** Applies a change through the same checks as any plan. @return true if the plan is now exactly what was asked */
    private boolean change(PlanChange change, List<String> answer) {
        ResponseDecision now = plan.decision();
        PlanningContext ready = rig.control().availability(incident);
        int drones = change.drones(now, ready);
        int helicopters = change.helicopters(now, ready);
        int robodogs = change.robodogs(now, ready);
        SearchStrategy pattern = change.pattern().orElse(now.strategy());
        if (drones == now.drones() && helicopters == now.helicopters() && robodogs == now.robodogs() && pattern.name().equals(now.strategy().name())) {
            answer.add("The plan already fits what you asked for, so nothing changed.");
            return true;
        }
        MissionPlan before = plan;
        try {
            plan = rig.control().revise(before, drones, pattern, helicopters, robodogs);
        } catch (PlanningException e) {
            answer.add("I can't make that change. " + AnswerWriter.plain(e.getMessage()) + " The plan stays as it was.");
            return false;
        }
        ResponseDecision result = plan.decision();
        boolean exact = result.drones() == drones && result.helicopters() == helicopters && result.robodogs() == robodogs;
        if (!exact) {
            // Record what the plan really got, not what was asked for, so the debrief and later answers are true.
            plan = rig.control().revise(before, result.drones(), pattern, result.helicopters(), result.robodogs()).withNotes(plan.notes());
        }
        answer.add(AnswerWriter.changed(now, result, exact));
        return exact;
    }

    private String launch(OptionalDouble stopAfterMinutes) {
        MissionControl control = rig.control();
        Mission mission;
        try {
            mission = control.launch(plan);
        } catch (MissionException e) {
            return "I could not launch the mission. " + AnswerWriter.plain(e.getMessage());
        }
        plan = null;
        boolean stopped = false;
        if (stopAfterMinutes.isPresent()) {
            control.runUntilSettled(Math.min(MAX_SECONDS, Math.round(stopAfterMinutes.getAsDouble() * 60)));
            if (!mission.isFinished()) {
                stopped = true;
                control.abort(mission, "stopped after " + AnswerWriter.minutes(stopAfterMinutes.getAsDouble()) + ", as requested");
            }
        }
        control.runUntilSettled(MAX_SECONDS);
        if (!mission.isFinished()) {
            control.abort(mission, "the mission took too long");
            control.runUntilSettled(MAX_SECONDS);
        }
        report = mission.report().orElseThrow(() -> new IllegalStateException("The mission did not end"));
        debrief = app.debriefer().debrief(report);
        return AnswerWriter.result(report, debrief, stopAfterMinutes, stopped);
    }

    // ---- cancelling ----------------------------------------------------------------------------

    private String cancel(boolean abort) {
        if (plan == null) {
            return report == null ? noPlan()
                    : "The mission is already over, so there is nothing left to " + (abort ? "stop" : "cancel") + ". "
                            + AnswerWriter.outcome(report);
        }
        rig.control().cancelPlan(plan);
        plan = null;
        return (abort ? "No mission was running yet, so I cancelled the plan instead. " : "I cancelled the plan. ")
                + "Nothing was launched. \"" + AnswerWriter.title(incident) + "\" still needs help: say \"make a new plan\" to plan it again, or send another report.";
    }

    // ---- where the conversation stands ---------------------------------------------------------

    private String noPlan() {
        if (incident == null) {
            return "There is no incident yet. " + AnswerWriter.WHAT_I_NEED;
        }
        if (incident.state() == IncidentState.COMPLETED) {
            return "The mission for \"" + AnswerWriter.title(incident) + "\" is already finished, so there is no plan to act on. Send a new report to plan another rescue.";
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
        if (plan != null) {
            ResponseDecision d = plan.decision();
            return "a plan is waiting for approval, with " + d.drones() + " drones, " + d.helicopters() + " helicopters, "
                    + d.robodogs() + " robodogs and the " + d.strategy().name() + " pattern.";
        }
        return report != null ? "the mission is over." : "the incident has no plan.";
    }

    private int coverage() {
        return rig.control().simulatedPeople(incident);
    }

    private AnswerWriter.Facts facts() {
        return new AnswerWriter.Facts(incident, plan, firstDecision, report, debrief, rig == null ? null : rig.control().availability(incident));
    }
}
