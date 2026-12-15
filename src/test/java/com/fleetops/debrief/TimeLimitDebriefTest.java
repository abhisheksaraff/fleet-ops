package com.fleetops.debrief;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.Json;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.LlmRequest;
import com.fleetops.mission.MissionReport;
import com.fleetops.mission.MissionStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** After the operator's time limit ended the search, the debrief says so and its advice is about time, not fewer units. */
class TimeLimitDebriefTest {

    private final List<LlmRequest> questions = new ArrayList<>();

    private static MissionReport stoppedByLimit(double minutes, int rescued) {
        return new MissionReport(TestData.verified(TestData.flood()), MissionStatus.ABORTED, 12, rescued, 0, 12 - rescued, 3600, 3600,
                List.of("Aborted: " + Debrief.timeLimitReason(minutes) + "."), 6, 2, 2, "", 1, 6, 2, 2);
    }

    private Debrief byAi(MissionReport report, String answer) {
        LlmClient ai = new LlmClient() {
            @Override
            public String name() {
                return "scripted";
            }

            @Override
            public String complete(LlmRequest request) {
                questions.add(request);
                return answer;
            }
        };
        return new LlmDebriefer(ai).debrief(report);
    }

    @Test
    void theTimeLimitIsReadFromTheReportAndSurvivesTheQuestion() {
        DebriefFacts facts = DebriefFacts.of(stoppedByLimit(30, 0));
        assertEquals(30, facts.timeLimit(), 1e-9);
        assertEquals(30, DebriefFacts.fromHeader(facts.toHeader()).timeLimit(), 1e-9);
        assertTrue(facts.toHeader().contains("the operator's time limit ended the search"), facts.toHeader());
    }

    @Test
    void anotherStopIsNotATimeLimit() {
        MissionReport report = new MissionReport(TestData.verified(TestData.flood()), MissionStatus.ABORTED, 12, 0, 0, 12, 3600, 3600,
                List.of("Aborted: stopped by the operator."), 6, 2, 2, "", 1, 6, 2, 2);
        assertFalse(DebriefFacts.of(report).stoppedByTimeLimit());
    }

    @Test
    void theFixedRulesExplainTheLimitAndAdviseMoreTime() {
        Debrief debrief = new PlainDebriefer().debrief(stoppedByLimit(30, 0));
        assertTrue(debrief.summary().startsWith("The 30-minute time limit ended the search: nobody was rescued"), debrief.summary());
        assertTrue(debrief.problems().getFirst().contains("ended at the 30-minute time limit"), debrief.problems().toString());
        assertTrue(debrief.nextTime().getFirst().startsWith("Allow more time than 30 minutes, or launch without a limit"), debrief.nextTime().toString());
        assertTrue(debrief.nextTime().stream().noneMatch(item -> item.contains("drones") || item.contains("fewer")), debrief.nextTime().toString());
        assertTrue(debrief.problems().stream().noneMatch(item -> item.startsWith("Aborted:")), debrief.problems().toString());
    }

    @Test
    void theAiIsToldAboutTheLimit() {
        byAi(stoppedByLimit(30, 0), answer("The 30-minute time limit ended the search before anyone was found.", "Allow more time for the search."));
        assertTrue(questions.getFirst().user().contains("Time limit that ended the search: 30.0 minutes"), questions.getFirst().user());
        assertTrue(questions.getFirst().system().contains("Time limit that ended the search"));
    }

    @Test
    void theAdviceSeenInTheGeminiReplayIsReplaced() {
        Debrief debrief = byAi(stoppedByLimit(30, 0), Json.write(Map.of(
                "summary", "The mission lasted 60 simulated minutes and was aborted by the operator after 30 minutes.",
                "wentWell", List.of(), "problems", List.of("12 people were never found."),
                "nextTime", List.of("Send 4 drones instead of 6, because 12 people were never found.",
                        "Send 1 helicopter instead of 2, because 12 people were never found."))));
        assertTrue(debrief.summary().contains("time limit ended the search"), debrief.summary());
        assertTrue(debrief.nextTime().getFirst().startsWith("Allow more time"), debrief.nextTime().toString());
        assertTrue(debrief.nextTime().stream().noneMatch(item -> item.contains("instead of")), debrief.nextTime().toString());
    }

    @Test
    void goodAdviceAboutTimeIsKept() {
        Debrief debrief = byAi(stoppedByLimit(30, 0), answer("The 30-minute time limit ended the search before anyone was found.",
                "Give the search a longer limit, such as 2 hours, because nobody was found in 30 minutes."));
        assertEquals("The 30-minute time limit ended the search before anyone was found.", debrief.summary());
        assertEquals(List.of("Give the search a longer limit, such as 2 hours, because nobody was found in 30 minutes."), debrief.nextTime());
    }

    private static String answer(String summary, String nextTime) {
        return Json.write(Map.of("summary", summary, "wentWell", List.of(), "problems", List.of(), "nextTime", List.of(nextTime)));
    }
}
