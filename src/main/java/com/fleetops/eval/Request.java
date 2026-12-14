package com.fleetops.eval;

import java.util.List;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * One user message, understood. A message can hold several things at once, for example a report with a
 * limit on drones, or a change together with a request to launch.
 *
 * @param kind what the message mainly is
 * @param report the report to check, without the user's own instructions (only for {@code REPORT})
 * @param change what to change in the plan; empty if nothing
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
        boolean launch,
        OptionalDouble stopAfterMinutes,
        Set<Topic> topics,
        List<String> problems,
        boolean aiFailed) {

    enum Kind {
        /** A new incident report. */
        REPORT,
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
    enum Topic { HELP, PLAN, REASON, PEOPLE, RESULT, TIME, PLACE, RANGE, FLEET, SEVERITY, AUTHOR, SAFETY }

    Request {
        topics = Set.copyOf(topics);
        problems = List.copyOf(problems);
    }

    static Request of(Kind kind) {
        return new Request(kind, "", PlanChange.NONE, false, OptionalDouble.empty(), Set.of(), List.of(), false);
    }
}
