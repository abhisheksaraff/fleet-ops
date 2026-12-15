package com.fleetops.eval;

import com.fleetops.app.FleetLayout;
import com.fleetops.debrief.Debrief;
import com.fleetops.domain.fleet.Carrier;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.Severity;
import com.fleetops.eval.Request.Topic;
import com.fleetops.mission.MissionReport;
import com.fleetops.plan.MissionPlan;
import com.fleetops.plan.PlanCompiler;
import com.fleetops.plan.PlanningContext;
import com.fleetops.plan.ResponseDecision;
import com.fleetops.safety.SafetyPolicy;
import com.fleetops.strategy.SearchStrategy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Words the answers of a {@link RescueSession}: plain sentences built from stored facts, never from a guess. */
final class AnswerWriter {

    static final String HOW_TO_GO_ON = "Reply \"approve\" to launch it, or tell me what to change (drones, helicopters, robodogs or search pattern).";
    static final String WHAT_I_NEED = "Send me a report that says what happened, where it is, and how many people are in danger.";
    static final String WHAT_I_DO = "I plan simulated rescue missions for floods, fires, earthquakes and famines, and can't help with anything else. "
            + WHAT_I_NEED + " I check the report, propose a plan, and launch it once you approve. "
            + "You can also change or cancel the plan, and ask about the plan or the mission result.";
    static final String EVERYTHING_IS_SIMULATED = "Everything here is simulated: the drones, robodogs, helicopters and rescues exist only in the simulation. "
            + "No real units are sent, and nobody is contacted. In a real emergency, please call your local emergency number.";
    static final String COULD_NOT_CHECK = "I couldn't check this report, because the AI service that checks reports didn't give a usable answer. "
            + "That says nothing about the report itself: it was not rejected. Nothing was planned from it. Please send the full report again.";

    static final String PLANNED_BY_RULES = "The AI planner didn't give a usable answer, so the plan comes from fixed rules instead.";

    private static final Pattern PLACE_IN_SUMMARY = Pattern.compile("\\[([^\\]]+)\\]");
    private static final Pattern CORRECTED = Pattern.compile(" ?Corrected later: .*$");
    private static final Pattern PLANNER_NOTE = Pattern.compile("\\[((?:AI asked|Raised) [^\\]]*)\\]");
    private static final Pattern COVERAGE = Pattern.compile("The report mentions \\d+ people(\\. The simulation covers .* The other )(\\d+)( were not simulated\\.)");
    private static final Pattern ABOUT_DEBRIEF = Pattern.compile("debrief|lesson|learn|\\bwell\\b|wrong|problem|improve|summar|report|how did");
    private static final Pattern KILOMETRES = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:km|kilomet)");

    /** What is known at this point of the conversation; anything may be null. */
    record Facts(Incident incident, MissionPlan plan, ResponseDecision firstDecision, MissionReport report, Debrief debrief, PlanningContext ready,
            Basis basis) {}

    private AnswerWriter() {}

    // ---- reports -------------------------------------------------------------------------------

    static String verified(Incident incident, Basis basis) {
        return "The report checks out: " + inShort(incident, basis);
    }

    private static String inShort(Incident incident, Basis basis) {
        String cut = basis.cut() ? "reduced from " + basis.people() : "";
        String people = String.join(", ", List.of(basis.peopleStated() ? "" : "estimated", cut).stream().filter(s -> !s.isEmpty()).toList());
        return "\"" + title(incident) + "\" (" + incident.type().keyword() + ", " + word(incident.severity()) + " severity"
                + (basis.severityStated() ? "" : " [estimated]") + ", " + people(incident.estimatedPeople()) + " at risk"
                + (people.isEmpty() ? "" : " [" + people + "]") + ").";
    }

    /**
     * What differs between two versions of an incident, for example "people from 12 to 30". A number that was
     * cut to the limit is named as it was given: "people in danger from 12 to 900 (reduced to 500)".
     */
    static List<String> differences(Incident before, Basis from, Incident after, Basis to) {
        List<String> changes = new ArrayList<>();
        if (from.peopleIn(before) != to.peopleIn(after)) {
            changes.add("people in danger from " + from.peopleIn(before) + " to " + to.peopleIn(after)
                    + (to.cut() ? " (reduced to " + after.estimatedPeople() + ")" : ""));
        }
        if (before.type() != after.type()) {
            changes.add("type from " + before.type().keyword() + " to " + after.type().keyword());
        }
        if (before.severity() != after.severity()) {
            changes.add("severity from " + word(before.severity()) + " to " + word(after.severity()));
        }
        GeoPoint oldPlace = before.area().center();
        GeoPoint newPlace = after.area().center();
        if (oldPlace.distanceKmTo(newPlace) > 0.01) {
            changes.add("location from " + point(oldPlace) + " to " + point(newPlace));
        }
        return changes;
    }

    /** The details of an offered mission that differ from the finished one. An estimate is marked, and never called a correction. */
    static String newDetails(Incident finished, Basis known, Incident next, Basis basis) {
        boolean estimated = false;
        List<String> changes = new ArrayList<>();
        for (String change : differences(finished, known, next, basis)) {
            boolean guess = change.startsWith("people") && !basis.peopleStated() || change.startsWith("severity") && !basis.severityStated();
            estimated |= guess;
            changes.add(change + (guess ? " (estimated)" : ""));
        }
        return changes.isEmpty() ? "" : (estimated ? " with these details: " : " with the corrected details: ") + String.join(", ", changes);
    }

    private static String point(GeoPoint p) {
        return String.format(Locale.ROOT, "(%.4f, %.4f)", p.lat(), p.lon());
    }

    /** Keeps the title true: a new place or type needs a new title, a new number of people is put into the old one. */
    static String correctedTitle(Incident old, Basis known, RescueSession.Details now, int people) {
        if (!now.movedFrom(old) && now.type() == old.type()) {
            return updated(old.title(), old, known, now, people);
        }
        String type = now.type().name().charAt(0) + now.type().keyword().substring(1);
        Optional<String> place = now.place().or(() -> now.movedFrom(old) ? Optional.empty() : place(old));
        return type + place.map(p -> " near " + p).orElse(" at " + point(now.center()));
    }

    /** The place in words, which the verification puts in brackets at the end of the summary. */
    private static Optional<String> place(Incident incident) {
        Matcher m = PLACE_IN_SUMMARY.matcher(currentSummary(incident));
        return m.find() ? Optional.of(m.group(1)) : Optional.empty();
    }

    /** Only the corrected part of a summary, if there is one, because the text before it may be outdated. */
    private static String currentSummary(Incident incident) {
        int corrected = incident.summary().lastIndexOf("Corrected later:");
        return corrected < 0 ? incident.summary() : incident.summary().substring(corrected);
    }

    /** The old summary, followed by the corrected facts so that nobody reads an outdated number as current. */
    static String correctedSummary(Incident old, Basis known, RescueSession.Details now, int people) {
        String earlier = updated(CORRECTED.matcher(old.summary()).replaceAll(""), old, known, now, people);
        return (earlier + " Corrected later: " + now.type().keyword() + ", " + word(now.severity()) + " severity, " + people(people) + " in danger, at "
                + now.place().or(() -> now.movedFrom(old) ? Optional.empty() : place(old)).map(p -> "[" + p + "] ").orElse("") + point(now.center()) + ".").strip();
    }

    /** Puts the corrected number of people and severity into a text about the old incident. */
    private static String updated(String text, Incident old, Basis known, RescueSession.Details now, int people) {
        String before = word(old.severity());
        return text.replaceAll("\\b" + known.peopleIn(old) + "(?= (?:\\p{L}+ )?(?:people|persons?|residents|hikers|villagers|survivors)\\b)", String.valueOf(people))
                .replaceAll("(?i)(?<=\\bseverity: ?|\\bseverity )" + before + "\\b|\\b" + before + "(?= severity\\b)", word(now.severity()));
    }

    static String word(Severity severity) {
        return severity.name().toLowerCase(Locale.ROOT);
    }

    /** True if the incident is already known to be at this place. */
    static boolean mentions(Incident incident, String place) {
        return (incident.title() + " " + currentSummary(incident)).toLowerCase(Locale.ROOT).contains(place.toLowerCase(Locale.ROOT));
    }

    static String newMission(Incident incident, Basis basis) {
        return "Here is a plan for a new mission: " + inShort(incident, basis);
    }

    static String rejected(String reason) {
        String details = reason.contains("(") && reason.endsWith(")") ? reason.substring(reason.indexOf('(') + 1, reason.length() - 1).strip() : "";
        String why;
        if (reason.startsWith("not a real incident")) {
            why = "It does not seem to describe people in danger right now at a place the fleet can go to.";
        } else if (reason.startsWith("confidence")) {
            why = "I'm not sure enough that this is really happening.";
        } else if (reason.startsWith("the location")) {
            why = "I can't tell where it is. Please name the town or give coordinates.";
        } else if (reason.startsWith("nobody")) {
            why = "It doesn't mention anyone in danger, so there is nobody to rescue.";
        } else {
            why = sentence(reason);
        }
        return "I checked this report and did not accept it, so nothing was planned from it. " + why
                + (details.isEmpty() ? "" : " Details: " + sentence(details))
                + " If that is wrong, send the report again with more detail.";
    }

    // ---- plans ---------------------------------------------------------------------------------

    static String plan(MissionPlan plan, ResponseDecision first, int coveredPeople, Basis basis) {
        StringBuilder text = new StringBuilder("The plan:\n");
        text.append(units(plan));
        for (String note : plan.notes()) {
            text.append("- Note: ").append(plain(note)).append('\n');
        }
        Matcher m = PLANNER_NOTE.matcher(first.rationale());
        while (m.find()) {
            text.append("- Note: ").append(plain(m.group(1))).append('\n');
        }
        notes(text, plan.incident(), basis);
        if (!basis.howToCorrect().isEmpty()) {
            text.append("- ").append(basis.howToCorrect()).append('\n');
        }
        int inDanger = basis.peopleIn(plan.incident());
        if (inDanger > coveredPeople) {
            text.append("- Note: ").append(basis.source(plan.incident())).append(", but the simulation covers at most ")
                    .append(coveredPeople).append(" of them. The other ").append(inDanger - coveredPeople).append(" are not simulated.\n");
        }
        if (plan.decision() == first) {
            text.append("Why: ").append(reason(first)).append('\n');
        }
        if (plannedByRules(first)) {
            text.append(PLANNED_BY_RULES).append('\n');
        }
        return text.append("\nNothing has been launched yet. ").append(HOW_TO_GO_ON).toString();
    }

    /** Says which details of the incident are estimated or were cut to a limit. */
    private static void notes(StringBuilder text, Incident incident, Basis basis) {
        basis.notes(incident).forEach(note -> text.append("- Note: ").append(note).append('\n'));
    }

    /** The minutes the rover needs to bring the drones and robodogs to the area; the search starts after that. */
    static double travelMinutes(MissionPlan plan) {
        return plan.depot().distanceKmTo(plan.staging()) / Carrier.SPEED_KMH * 60;
    }

    private static String units(MissionPlan plan) {
        ResponseDecision d = plan.decision();
        double km = plan.depot().distanceKmTo(plan.staging());
        return String.format(Locale.ROOT, "- %s to search an area of %.0f by %.0f km, using the %s pattern%n- %s to pick people up%n- %s to search on the ground%n"
                        + "- The rover brings the drones and robodogs there: %.0f km, about %.0f minutes%n",
                count(d.drones(), "drone"), plan.incident().area().sideKm(), plan.incident().area().sideKm(), pattern(d.strategy()),
                count(d.helicopters(), "helicopter"), count(d.robodogs(), "robodog"), km, km / Carrier.SPEED_KMH * 60);
    }

    static String changed(ResponseDecision before, ResponseDecision after, boolean exact) {
        List<String> changes = new ArrayList<>();
        difference(changes, "drones", before.drones(), after.drones());
        difference(changes, "helicopters", before.helicopters(), after.helicopters());
        difference(changes, "robodogs", before.robodogs(), after.robodogs());
        if (!before.strategy().name().equals(after.strategy().name())) {
            changes.add("search pattern from " + before.strategy().name() + " to " + after.strategy().name());
        }
        String what = changes.isEmpty() ? "The plan stays the same." : "I changed the plan: " + String.join(", ", changes) + ".";
        return exact ? what : "I couldn't do exactly what you asked; the note in the plan says why. " + what;
    }

    private static void difference(List<String> changes, String name, int before, int after) {
        if (before != after) {
            changes.add(name + " from " + before + " to " + after);
        }
    }

    /** True if the fixed rules planned because the AI could not. */
    static boolean plannedByRules(ResponseDecision decision) {
        return decision.plannedBy().startsWith("rules");
    }

    /** The planner's reason without the technical notes added to it. */
    private static String reason(ResponseDecision decision) {
        String text = decision.rationale();
        int notes = text.indexOf(" [");
        return plain((notes < 0 ? text : text.substring(0, notes)).strip());
    }

    private static String pattern(SearchStrategy strategy) {
        return strategy.name().equals("lawnmower") ? "lawnmower (back and forth)" : strategy.name();
    }

    // ---- results -------------------------------------------------------------------------------

    static String outcome(MissionReport report) {
        String people = report.rescued() == report.people()
                ? (report.people() == 1 ? "The one person in the simulation was rescued" : "All " + report.people() + " people in the simulation were rescued")
                : report.rescued() + " of the " + report.people() + " people in the simulation were rescued";
        String end = switch (report.status()) {
            case COMPLETED -> "The mission is complete. ";
            case ABORTED -> "The mission was stopped early. ";
            default -> "The mission ended, but not everyone could be helped. ";
        };
        return end + people + String.format(Locale.ROOT, ", in about %.0f simulated minutes including the way home.", report.seconds() / 60);
    }

    /**
     * The note about people who were not simulated. The mission only knows the number it was planned for, so the
     * sentence is put right when that number was estimated or cut to the limit.
     */
    static String coverageNote(String note, Incident incident, Basis basis) {
        Matcher m = COVERAGE.matcher(note);
        int missed = basis.peopleIn(incident) - incident.estimatedPeople();
        return m.matches() ? basis.source(incident) + m.group(1) + (Integer.parseInt(m.group(2)) + missed) + m.group(3) : note;
    }

    static String result(MissionReport report, Debrief debrief, OptionalDouble limit, boolean stopped, Basis basis) {
        StringBuilder text = new StringBuilder("I launched the mission. ").append(outcome(report));
        if (limit.isPresent()) {
            text.append(stopped
                    ? " I stopped the search after " + minutes(limit.getAsDouble()) + ", as you asked, and brought every unit back."
                    : " It was over before your limit of " + minutes(limit.getAsDouble()) + ".");
        }
        text.append("\n- Sent: ").append(count(report.drones(), "drone")).append(", ").append(count(report.helicopters(), "helicopter"))
                .append(" and ").append(count(report.robodogs(), "robodog")).append('\n');
        if (report.foundNotRescued() > 0) {
            text.append("- Found but not picked up: ").append(report.foundNotRescued()).append('\n');
        }
        if (report.notFound() > 0) {
            text.append("- Not found: ").append(report.notFound()).append('\n');
        }
        notes(text, report.incident(), basis);
        for (String note : report.notes()) {
            if (!note.startsWith("Aborted:") && !note.contains("people were never found") && !note.contains("people were found but")) {
                text.append("- Note: ").append(plain(note)).append('\n');
            }
        }
        text.append('\n').append(debrief(debrief));
        if (report.rescued() < report.people()) {
            text.append("\n\nThere are still people to help. Say \"make a new plan\" to send the fleet again.");
        }
        return text.toString();
    }

    private static String debrief(Debrief debrief) {
        StringBuilder text = new StringBuilder("Debrief: ").append(plain(debrief.summary()));
        section(text, "Went well", debrief.wentWell());
        section(text, "Problems", debrief.problems());
        section(text, "Next time", debrief.nextTime());
        if (!debrief.ai()) {
            text.append("\nThe AI didn't give a usable debrief, so this one comes from fixed rules instead.");
        }
        return text.toString();
    }

    private static void section(StringBuilder text, String title, List<String> items) {
        if (!items.isEmpty()) {
            text.append("\n").append(title).append(": ").append(String.join(" ", items.stream().map(AnswerWriter::plain).toList()));
        }
    }

    // ---- questions -----------------------------------------------------------------------------

    static String answerTo(Set<Topic> topics, String question, Facts facts) {
        List<String> answers = new ArrayList<>();
        for (Topic topic : Topic.values()) {
            if (topics.contains(topic)) {
                answers.add(answerTo(topic, question.toLowerCase(Locale.ROOT), facts));
            }
        }
        return String.join("\n", answers.stream().distinct().toList());
    }

    private static String answerTo(Topic topic, String question, Facts f) {
        switch (topic) {
            case HELP:
                return WHAT_I_DO;
            case REALITY:
                return EVERYTHING_IS_SIMULATED;
            case RANGE:
                return range(question);
            case SAFETY:
                return String.format(Locale.ROOT, "Every move is checked before it starts: the unit must be ready, stay within %.0f km of its base, "
                                + "and have enough battery to do the job, get home and keep %.0f%% in reserve. These checks can't be switched off.",
                        SafetyPolicy.DEFAULT_SERVICE_RADIUS_KM, SafetyPolicy.DEFAULT_RESERVE_PERCENT);
            case FLEET:
                return fleet(f);
            default:
                break;
        }
        if (f.incident() == null) {
            return "I can't answer that yet, because no incident has been reported. " + WHAT_I_NEED;
        }
        Incident i = f.incident();
        return switch (topic) {
            case PEOPLE -> (f.basis().aboutPeople(i).isEmpty() ? f.basis().source(i) + " at risk." : f.basis().aboutPeople(i)) + (f.report() == null ? "" : " " + outcome(f.report()));
            case PLACE -> {
                GeoPoint c = i.area().center();
                yield String.format(Locale.ROOT, "\"%s\" is at %.4f, %.4f. The search area is %.0f by %.0f km.", title(i), c.lat(), c.lon(),
                        i.area().sideKm(), i.area().sideKm());
            }
            case SEVERITY -> "\"" + title(i) + "\" is rated " + word(i.severity()) + " severity."
                    + (f.basis().severityStated() ? "" : " " + f.basis().aboutSeverity(i));
            case RESULT -> f.report() == null ? "No mission has been launched for \"" + title(i) + "\" yet, so there is no result."
                    : outcome(f.report()) + missing(f.report()) + (ABOUT_DEBRIEF.matcher(question).find() ? "\n" + debrief(f.debrief()) : "");
            case TIME -> time(f);
            case REASON -> why(f);
            case AUTHOR -> f.firstDecision() == null ? "There is no plan yet."
                    : plannedByRules(f.firstDecision()) ? "The AI planner didn't give a usable answer, so fixed rules made the plan." + changedByYou(f)
                    : "The AI planner proposed the plan, and fixed rules checked it." + changedByYou(f);
            default -> planNow(f);
        };
    }

    private static String missing(MissionReport r) {
        return r.rescued() == r.people() ? "" : " Found but not picked up: " + r.foundNotRescued() + ". Not found: " + r.notFound() + ".";
    }

    private static String planNow(Facts f) {
        if (f.plan() != null) {
            return "The plan for \"" + title(f.incident()) + "\":\n" + units(f.plan()).stripTrailing();
        }
        if (f.report() != null) {
            MissionReport r = f.report();
            return "The mission for \"" + title(f.incident()) + "\" is over. It used " + count(r.drones(), "drone") + ", "
                    + count(r.helicopters(), "helicopter") + " and " + count(r.robodogs(), "robodog") + ".";
        }
        return "There is no plan for \"" + title(f.incident()) + "\" right now. Say \"make a new plan\" to get one.";
    }

    private static String why(Facts f) {
        if (f.firstDecision() == null) {
            return "There is no plan yet, so there is nothing to explain.";
        }
        StringBuilder text = new StringBuilder("The reason for the first plan: ").append(reason(f.firstDecision()));
        if (plannedByRules(f.firstDecision())) {
            text.append(" The AI planner didn't give a usable answer, so fixed rules made this plan.");
        }
        text.append(changedByYou(f));
        if (f.plan() != null) {
            f.plan().notes().forEach(note -> text.append(' ').append(plain(note)));
        }
        if (f.report() != null) {
            text.append("\nAbout the result: ").append(outcome(f.report())).append(missing(f.report()));
            f.report().notes().forEach(note -> text.append(' ').append(plain(note)));
        }
        return text.toString();
    }

    private static String changedByYou(Facts f) {
        String changes = f.plan() != null ? f.plan().decision().operatorChanges().orElse("") : f.report() != null ? f.report().operatorChange() : "";
        return changes.isEmpty() ? "" : " You changed it afterwards: " + changes + ".";
    }

    private static String time(Facts f) {
        if (f.report() != null) {
            return outcome(f.report());
        }
        if (f.plan() == null) {
            return planNow(f);
        }
        double km = f.plan().depot().distanceKmTo(f.plan().staging());
        return String.format(Locale.ROOT, "The rover needs about %.0f minutes to drive the %.0f km to the area, and the search starts after that. "
                + "I only know the total once the mission has been simulated. You can set a limit, for example \"launch, but stop after 90 minutes\".",
                km / Carrier.SPEED_KMH * 60, km);
    }

    private static String range(String question) {
        double range = PlanCompiler.roverRangeKm();
        Matcher m = KILOMETRES.matcher(question);
        String reason = String.format(Locale.ROOT, "The rover can work up to about %.0f km from its base, because its battery has to cover the drive there and back and keep %.0f%% in reserve.",
                range, SafetyPolicy.DEFAULT_RESERVE_PERCENT);
        String answer = "";
        if (m.find()) {
            answer = Double.parseDouble(m.group(1)) <= range ? "Yes, " + m.group(1) + " km is within reach. " : "No, " + m.group(1) + " km is too far. ";
        }
        return answer + reason + " When a new incident is far away, I move the fleet to a base near it first.";
    }

    private static String fleet(Facts f) {
        FleetLayout all = FleetLayout.DEFAULT;
        String text = "The fleet has 1 rover that carries " + count(all.dronesPerRover(), "drone") + " and " + count(all.robodogsPerRover(), "robodog")
                + ", and " + count(all.helicopters(), "helicopter") + ".";
        PlanningContext r = f.ready();
        return r == null ? text : text + " Ready now: " + count(r.availableDrones(), "drone") + ", " + count(r.availableRobodogs(), "robodog")
                + " and " + count(r.availableHelicopters(), "helicopter") + ".";
    }

    static String unclear(boolean aiFailed, boolean hasIncident) {
        return "I'm not sure what you would like me to do"
                + (aiFailed ? ", and the AI that helps me understand messages didn't give a usable answer" : "") + ". I only handle simulated rescue missions. "
                + (hasIncident ? "You can say things like \"use 4 drones\", \"use the spiral pattern\", \"approve\", \"cancel\" or \"why this plan?\"." : WHAT_I_NEED);
    }

    // ---- wording -------------------------------------------------------------------------------

    /** The title without a full stop, so it fits inside a sentence. */
    static String title(Incident incident) {
        return incident.title().replaceAll("[.\\s]+$", "");
    }

    static String people(int n) {
        return n == 1 ? "1 person" : n + " people";
    }

    static String minutes(double minutes) {
        String n = minutes == Math.rint(minutes) ? String.valueOf((long) minutes) : String.format(Locale.ROOT, "%.1f", minutes);
        return n + (n.equals("1") ? " minute" : " minutes");
    }

    private static String count(int n, String unit) {
        return (n == 0 ? "no" : String.valueOf(n)) + " " + unit + (n == 1 ? "" : "s");
    }

    /** Rewrites a message made for the operator's screen: no unit ids, no "(s)". */
    static String plain(String note) {
        String text = note.replaceAll("\\bROVER_\\d+\\b", "the rover")
                .replaceAll("\\bDRONE_(\\d+)\\b", "drone $1").replaceAll("\\bROBODOG_(\\d+)\\b", "robodog $1").replaceAll("\\bHELI_(\\d+)\\b", "helicopter $1");
        text = text.replaceAll("\\b1 (\\w+)\\(s\\) are\\b", "1 $1 is").replaceAll("\\b1 (\\w+)\\(s\\)", "1 $1").replace("(s)", "s")
                .replaceAll("; 1 were requested", "; 1 was requested");
        return sentence(text);
    }

    private static String sentence(String text) {
        String t = text.strip();
        if (t.isEmpty()) {
            return t;
        }
        t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
        return t.matches("(?s).*[.!?]") ? t : t + ".";
    }
}
