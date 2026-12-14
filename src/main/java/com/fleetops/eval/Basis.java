package com.fleetops.eval;

import com.fleetops.domain.incident.Incident;
import com.fleetops.intel.Assessment;
import java.util.List;

/**
 * Where the number of people and the severity of an incident come from, so that an answer never passes off
 * an estimate, or a number that was cut to the limit, as what the report says.
 *
 * @param peopleStated true if the report or the user gave this number of people
 * @param severityStated true if the report or the user named this severity
 * @param people the number of people before it was cut to {@link Assessment#MAX_PEOPLE}, or 0 if it was not cut
 */
record Basis(boolean peopleStated, boolean severityStated, int people) {

    /** Everything was stated and nothing was cut. */
    static final Basis STATED = new Basis(true, true, 0);

    /** Compares what the AI read from a report with the report itself. */
    static Basis of(String report, Incident incident, int peopleBeforeLimit) {
        boolean cut = peopleBeforeLimit > incident.estimatedPeople();
        return new Basis(Correction.statesPeople(report, cut ? peopleBeforeLimit : incident.estimatedPeople()),
                Correction.statesSeverity(report, incident.severity()), cut ? peopleBeforeLimit : 0);
    }

    boolean cut() {
        return people > 0;
    }

    /** The number of people in danger as far as known, also above the limit. */
    int peopleIn(Incident incident) {
        return cut() ? people : incident.estimatedPeople();
    }

    /** The same for a number of people that is not part of an incident yet. */
    int peopleIn(int withinLimit) {
        return cut() ? people : withinLimit;
    }

    /** "The report mentions 30 people", or the same for an estimate. */
    String source(Incident incident) {
        String n = AnswerWriter.people(peopleIn(incident));
        return peopleStated ? "The report mentions " + n : "The estimate is " + n;
    }

    /** What to know about the number of people; empty if it is simply the reported one. */
    String aboutPeople(Incident incident) {
        String estimate = peopleStated ? "" : AnswerWriter.people(peopleIn(incident)) + " is an estimate, because the report doesn't clearly state this number.";
        if (!cut()) {
            return estimate;
        }
        return (peopleStated ? source(incident) + "." : estimate) + " I reduced the number to " + incident.estimatedPeople()
                + ", because one plan can cover at most " + Assessment.MAX_PEOPLE + " people.";
    }

    /** What to know about the severity; empty if it is simply the reported one. */
    String aboutSeverity(Incident incident) {
        String level = AnswerWriter.word(incident.severity());
        return severityStated ? "" : Character.toUpperCase(level.charAt(0)) + level.substring(1)
                + " severity is an estimate, because the report doesn't clearly state it.";
    }

    /** Everything that is not simply as reported, one sentence or two each. */
    List<String> notes(Incident incident) {
        return List.of(aboutPeople(incident), aboutSeverity(incident)).stream().filter(note -> !note.isEmpty()).toList();
    }

    /** How to replace the estimates; empty without any. */
    String howToCorrect() {
        return peopleStated && severityStated ? ""
                : "If you know better, tell me, for example " + (peopleStated ? "" : "\"Update: 14 people\"")
                        + (peopleStated || severityStated ? "" : " or ") + (severityStated ? "" : "\"severity is high\"") + ".";
    }
}
