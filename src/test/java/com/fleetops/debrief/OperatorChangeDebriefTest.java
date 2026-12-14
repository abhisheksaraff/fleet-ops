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
import com.fleetops.plan.ResponseDecision;
import com.fleetops.strategy.SearchStrategies;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A debrief says when the operator changed the plan, does not call it a problem and does not advise undoing it. */
class OperatorChangeDebriefTest {

    private static final String SAME_FLEET = "Use the same fleet again for a similar incident.";
    private static final String GOOD_SUMMARY = "Before launch, the operator changed drones from 6 to 5. All 12 people were rescued in 110 minutes.";
    private static final String GOOD = answer(GOOD_SUMMARY, List.of(), SAME_FLEET);

    private final List<LlmRequest> questions = new ArrayList<>();

    // ---- what the AI is told -----------------------------------------------------------------------

    @Test
    void theAiIsToldThatTheChangeWasMadeBeforeLaunch() {
        debrief(everyoneRescued("drones 6 to 5"), GOOD);
        String question = questions.getFirst().user();
        assertTrue(question.contains("Changed by the operator before launch: drones 6 to 5\n"), question);
        assertTrue(question.contains("Changed during the mission: nothing\n"), question);
        assertFalse(questions.getFirst().system().contains("first plan was wrong"));
    }

    @Test
    void theAiIsToldWhenNothingWasChangedAndWhenTheMissionWasStopped() {
        debrief(everyoneRescued(""), answer("All 12 people were rescued.", List.of(), SAME_FLEET));
        assertTrue(questions.getFirst().user().contains("Changed by the operator before launch: nothing\n"));

        questions.clear();
        debrief(report(MissionStatus.ABORTED, 0, 0, 12, "drones 6 to 5"), GOOD);
        assertTrue(questions.getFirst().user().contains("Changed during the mission: nothing in the plan, but the mission was stopped early\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "drones 6 to 5", "drones 6 to 5, search pattern lawnmower to spiral"})
    void theFactsSurviveTheTripThroughTheQuestion(String change) {
        DebriefFacts facts = DebriefFacts.of(everyoneRescued(change));
        assertEquals(change, DebriefFacts.fromHeader(facts.toHeader()).operatorChange());
    }

    // ---- what is accepted and what is not ----------------------------------------------------------

    @Test
    void aCorrectDebriefIsKeptAsItIs() {
        Debrief debrief = debrief(everyoneRescued("drones 6 to 5"), GOOD);
        assertEquals(GOOD_SUMMARY, debrief.summary());
        assertEquals(List.of(SAME_FLEET), debrief.nextTime());
        assertTrue(debrief.problems().isEmpty());
        assertTrue(debrief.ai());
        assertEquals(1, questions.size());
    }

    @Test
    void theDebriefSeenInTheRealRunIsRejectedAndTheCorrectedOneIsUsed() {
        Debrief debrief = debrief(everyoneRescued("drones 6 to 5"),
                answer("The mission in Canmore rescued all 12 people.", List.of("The operator changed the plan by reducing drones from 6 to 5."),
                        "Send 6 drones instead of 5, because the operator changed the plan during the mission."), GOOD);
        assertEquals(GOOD_SUMMARY, debrief.summary());
        assertTrue(debrief.ai());
        assertEquals(2, questions.size());
        assertTrue(questions.get(1).user().contains("before launch, not during the mission"), questions.get(1).user());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "The operator changed the plan during the mission, and all 12 people were rescued.",
        "All 12 people were rescued. The plan was adjusted mid-mission.",
        "All 12 people were rescued after the operator reduced the drones while the units were flying."})
    void aChangePlacedDuringTheMissionIsRejected(String summary) {
        assertFallsBack(everyoneRescued("drones 6 to 5"), answer(summary, List.of(), SAME_FLEET));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "The operator reduced the drones before launch.",
        "The original plan was changed.",
        "Only 5 drones were sent instead of 6.",
        "Drones went from six to five."})
    void aChangeListedAsAProblemIsRejected(String problem) {
        assertFallsBack(everyoneRescued("drones 6 to 5"), answer(GOOD_SUMMARY, List.of(problem), SAME_FLEET));
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Send 6 drones instead of 5 to finish sooner.",
        "Send one more drone to finish sooner.",
        "Send more drones to search faster.",
        "Use the original plan."})
    void adviceToUndoTheChangeIsRejected(String advice) {
        assertFallsBack(everyoneRescued("drones 6 to 5"), answer(GOOD_SUMMARY, List.of(), advice));
    }

    @Test
    void adviceToGoBackToTheOtherSearchPatternIsRejected() {
        MissionReport report = everyoneRescued("search pattern lawnmower to spiral");
        assertFallsBack(report, answer("All 12 people were rescued.", List.of(), "Use the lawnmower pattern instead of spiral."));
    }

    @Test
    void adviceThatFollowsFromTheMissionIsKept() {
        String fewerHelicopters = "Send 1 helicopter instead of 2, because all 12 people were rescued in 110 minutes.";
        assertEquals(List.of(fewerHelicopters),
                debrief(everyoneRescued("drones 6 to 5"), answer(GOOD_SUMMARY, List.of(), fewerHelicopters)).nextTime());

        // People really were left behind: more drones is a lesson from the mission, even if the operator had chosen fewer.
        String moreDrones = "Send 6 drones instead of 5, because 2 people were never found.";
        Debrief debrief = debrief(report(MissionStatus.INCOMPLETE, 10, 0, 2, "drones 6 to 5"),
                answer("10 of 12 people were rescued.", List.of("2 people were never found."), moreDrones));
        assertEquals(List.of(moreDrones), debrief.nextTime());
        assertEquals(List.of("2 people were never found."), debrief.problems());
    }

    @Test
    void aChangeThatNeverHappenedIsRejected() {
        assertFallsBack(everyoneRescued(""), answer("All 12 people were rescued after the operator changed the plan.", List.of(), SAME_FLEET));
    }

    // ---- the fixed rules ---------------------------------------------------------------------------

    @Test
    void theFixedRulesFollowTheSameRules() {
        for (String change : List.of("drones 6 to 5", "drones 4 to 5", "helicopters 1 to 2", "search pattern lawnmower to spiral")) {
            MissionReport report = everyoneRescued(change);
            Debrief debrief = new PlainDebriefer().debrief(report);
            assertTrue(debrief.summary().contains("Before launch, the operator changed "), debrief.summary());
            assertTrue(debrief.problems().isEmpty(), debrief.problems().toString());
            assertFalse(debrief.nextTime().isEmpty());
            assertEquals(Optional.empty(), OperatorChanges.of(DebriefFacts.of(report))
                    .misreportedIn(debrief.summary(), debrief.wentWell(), debrief.problems(), debrief.nextTime()), change);
        }
    }

    @Test
    void theFixedRulesStillReportPeopleWhoWereLeftBehind() {
        Debrief debrief = new PlainDebriefer().debrief(report(MissionStatus.INCOMPLETE, 10, 0, 2, "drones 6 to 5"));
        assertEquals(List.of("2 people were never found."), debrief.problems());
        assertTrue(debrief.nextTime().getFirst().startsWith("Send more drones"), debrief.nextTime().toString());
    }

    // ---- several changes ---------------------------------------------------------------------------

    @Test
    void severalChangesAreReportedAsOneDifferenceFromTheProposedPlan() {
        ResponseDecision proposed = new ResponseDecision(6, SearchStrategies.LAWNMOWER, 2, 2, "Many people.", "mock");
        assertEquals(Optional.empty(), proposed.operatorChanges());

        ResponseDecision changed = proposed.edited(4, SearchStrategies.LAWNMOWER, 2, 2).edited(5, SearchStrategies.SPIRAL, 2, 2);
        assertEquals(Optional.of("drones 6 to 5, search pattern lawnmower to spiral"), changed.operatorChanges());

        assertEquals(Optional.empty(), changed.edited(6, SearchStrategies.LAWNMOWER, 2, 2).operatorChanges());
    }

    // ---- helpers -----------------------------------------------------------------------------------

    private void assertFallsBack(MissionReport report, String badAnswer) {
        Debrief debrief = debrief(report, badAnswer, badAnswer);
        assertEquals(2, questions.size(), "one second try");
        assertFalse(debrief.ai(), debrief.toString());
        Debrief rules = new PlainDebriefer().debrief(report);
        assertEquals(rules.summary(), debrief.summary());
        assertEquals(rules.nextTime(), debrief.nextTime());
    }

    private Debrief debrief(MissionReport report, String... answers) {
        LlmClient ai = new LlmClient() {
            private int next;

            @Override
            public String name() {
                return "scripted";
            }

            @Override
            public String complete(LlmRequest request) {
                questions.add(request);
                return answers[next++];
            }
        };
        return new ResilientDebriefer(new LlmDebriefer(ai), new PlainDebriefer()).debrief(report);
    }

    private static String answer(String summary, List<String> problems, String nextTime) {
        return Json.write(Map.of("summary", summary, "wentWell", List.of(), "problems", problems, "nextTime", List.of(nextTime)));
    }

    private static MissionReport everyoneRescued(String change) {
        return report(MissionStatus.COMPLETED, 12, 0, 0, change);
    }

    private static MissionReport report(MissionStatus status, int rescued, int foundNotRescued, int notFound, String change) {
        return new MissionReport(TestData.verified(TestData.flood()), status, 12, rescued, foundNotRescued, notFound, 6606, 6606, List.of(),
                5, 2, 2, change, 1, 6, 2, 2);
    }
}
