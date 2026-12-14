package com.fleetops.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.LlmException;
import com.fleetops.ai.MockLlmClient;
import com.fleetops.domain.incident.Severity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The AI's numbers are never trusted: they are checked, limited, and replaced by fixed rules when unusable. */
class PlannerLimitsTest {

    private static final String GOOD = answer("2", "1", "1", "spiral");

    private static PlanningContext ready(int drones, int helicopters, int robodogs) {
        return new PlanningContext(TestData.verified(TestData.flood()), drones, helicopters, robodogs);
    }

    private static String answer(String drones, String helicopters, String robodogs, String pattern) {
        return "{\"drones\": " + drones + ", \"helicopters\": " + helicopters + ", \"robodogs\": " + robodogs
                + ", \"strategy\": \"" + pattern + "\", \"rationale\": \"because\"}";
    }

    @Test
    void aSensibleAnswerIsUsedAsItIs() {
        ResponseDecision d = new LlmResponsePlanner(MockLlmClient.scripted(GOOD)).decide(ready(6, 2, 2));
        assertEquals(2, d.drones());
        assertEquals(1, d.helicopters());
        assertEquals(1, d.robodogs());
        assertEquals("spiral", d.strategy().name());
    }

    @Test
    void tooManyUnitsAreCutToWhatIsReadyAndExplained() {
        ResponseDecision d = new LlmResponsePlanner(MockLlmClient.scripted(answer("50", "50", "50", "lawnmower"))).decide(ready(6, 2, 2));
        assertEquals(6, d.drones());
        assertEquals(2, d.helicopters());
        assertEquals(2, d.robodogs());
        assertTrue(d.rationale().contains("AI asked for 50 drones; only 6 are ready"), d.rationale());
    }

    @Test
    void aPlanAlwaysHasAHelicopterWhenOneIsReady() {
        ResponseDecision d = new LlmResponsePlanner(MockLlmClient.scripted(answer("2", "0", "0", "lawnmower"))).decide(ready(6, 2, 2));
        assertEquals(1, d.helicopters());
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]", "{}", "{\"drones\": 0, \"helicopters\": 1, \"strategy\": \"spiral\"}",
            "{\"drones\": 2, \"helicopters\": -1, \"strategy\": \"spiral\"}", "{\"drones\": 2, \"helicopters\": 1, \"strategy\": \"zigzag\"}",
            "{\"drones\": \"many\", \"helicopters\": 1, \"strategy\": \"spiral\"}"})
    void anUnusableAnswerGetsOneMoreTry(String bad) {
        MockLlmClient ai = MockLlmClient.scripted(bad, GOOD);
        assertEquals(2, new LlmResponsePlanner(ai).decide(ready(6, 2, 2)).drones());
        assertEquals(2, ai.requests().size());
        assertThrows(PlanningException.class, () -> new LlmResponsePlanner(MockLlmClient.scripted(bad, bad)).decide(ready(6, 2, 2)));
    }

    @Test
    void theFixedRulesTakeOverWhenTheAiFailsAndSaySo() {
        MockLlmClient broken = new MockLlmClient(request -> {
            throw new LlmException("no connection", true);
        });
        ResponseDecision d = new ResilientPlanner(new LlmResponsePlanner(broken), new RuleBasedPlanner()).decide(ready(6, 2, 2));
        assertEquals("rules", d.plannedBy());
        assertTrue(d.rationale().contains("The AI planner was unavailable"), d.rationale());
    }

    @Test
    void noReadyDroneIsAnErrorForBothPlanners() {
        assertThrows(PlanningException.class, () -> new RuleBasedPlanner().decide(ready(0, 2, 2)));
        assertThrows(PlanningException.class, () -> new LlmResponsePlanner(MockLlmClient.scripted(GOOD)).decide(ready(0, 2, 2)));
    }

    @ParameterizedTest
    @CsvSource({"LOW, 1, 1", "MODERATE, 2, 1", "HIGH, 3, 2", "CRITICAL, 4, 2"})
    void theFixedRulesFollowTheSeverity(Severity severity, int drones, int robodogs) {
        assertEquals(drones, RuleBasedPlanner.droneCountFor(severity));
        assertEquals(robodogs, RuleBasedPlanner.robodogCountFor(severity));
    }

    @ParameterizedTest
    @CsvSource({"0, 1", "1, 1", "4, 1", "5, 2", "8, 2", "9, 3", "500, 3"})
    void theFixedRulesWantOneHelicopterForFourPeople(int people, int helicopters) {
        assertEquals(helicopters, RuleBasedPlanner.helicoptersFor(people));
    }
}
