package com.fleetops.eval;

import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * One user message, understood. A message can hold several things at once, for example a report with a
 * limit on drones, or a change together with a request to launch.
 *
 * @param kind what the message mainly is
 * @param report the report to check, without the user's own instructions (for {@code REPORT}, and for a {@code CORRECTION} that could also be a report)
 * @param change what to change in the plan; empty if nothing
 * @param correction what to put right in the current incident (only for {@code CORRECTION})
 * @param launch true only if the user clearly asked to launch in their own words
 * @param stopAfterMinutes the time limit given with a launch
 * @param topics what the user asked about
 * @param problems parts of the message that cannot be followed, each explained in a full sentence
 * @param aiFailed true if the AI was needed to understand the message but did not help
 */
record Request(
        Kind kind,
        String report,
        PlanChange change,
        Correction correction,
        boolean launch,
        OptionalDouble stopAfterMinutes,
        Set<Topic> topics,
        List<String> problems,
        boolean aiFailed) {

    enum Kind {
        /** A new incident report. */
        REPORT,
        /** The current incident has other facts than first reported. */
        CORRECTION,
        /** Change, approve or launch the plan. */
        INSTRUCTION,
        /** Make a new plan for the current incident. */
        PLAN,
        /** Drop the plan. */
        CANCEL,
        /** Stop the mission. */
        ABORT,
        /** Do not launch (yet). */
        HOLD,
        /** It sounds like approval, but not clearly enough to launch. */
        UNSURE_APPROVAL,
        QUESTION,
        /** Nothing this agent does. */
        OTHER,
        /** Could be about the rescue, but it is not clear what is wanted. */
        UNCLEAR
    }

    /** The things that can be asked about. */
    enum Topic { HELP, PLAN, REASON, PEOPLE, RESULT, TIME, PLACE, RANGE, FLEET, SEVERITY, AUTHOR, SAFETY,
        /** Whether the units, the people or the rescue are real. */
        REALITY }

    Request {
        topics = Set.copyOf(topics);
        problems = List.copyOf(problems);
    }

    static Request correcting(Correction correction, String report, Request wishes, List<String> problems) {
        return new Request(Kind.CORRECTION, report, wishes.change(), correction, wishes.launch(), wishes.stopAfterMinutes(), wishes.topics(), problems, false);
    }

    /** The same wishes for the plan, but nothing is launched. A time limit stays, so the answer can say how to use it. */
    Request withoutLaunch() {
        return new Request(Kind.INSTRUCTION, "", change, Correction.NONE, false, stopAfterMinutes, Set.of(), List.of(), false);
    }

    static Request of(Kind kind) {
        return new Request(kind, "", PlanChange.NONE, Correction.NONE, false, OptionalDouble.empty(), Set.of(), List.of(), false);
    }
}
