package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.LlmRequest;
import com.fleetops.app.AppContext;
import com.fleetops.config.AppConfig;
import com.fleetops.domain.incident.Severity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** An estimate, or a number that was cut to the limit, is never passed off as what the report says. */
class BasisTest {

    private static final String FLOOD = "Flood in Canmore, Alberta (51.0884, -115.3479). ";
    private static final String VAGUE = FLOOD + "People are stranded on rooftops.";
    private static final String HUGE = FLOOD + "900 people are stranded. Severity: high.";

    /** The number of people the AI reads from the next report, or null to let the offline AI answer as usual. */
    private Integer aiReads;
    private final AppContext app = AppContext.create(TestData.mockConfig(AppConfig.MEMORY_DB_URL), TestData.CLOCK, real -> new LlmClient() {
        @Override
        public String name() {
            return real.name();
        }

        @Override
        public String complete(LlmRequest request) {
            String answer = real.complete(request);
            return aiReads == null ? answer : answer.replaceAll("\"estimatedPeople\":\\s*\\d+", "\"estimatedPeople\":" + aiReads);
        }
    });
    private final RescueSession session = new RescueSession(app);

    @AfterEach
    void close() {
        app.shutdown();
    }

    private String say(String message) {
        return session.answer(message);
    }

    private static void assertHas(String answer, String... texts) {
        for (String text : texts) {
            assertTrue(answer.contains(text), "expected \"" + text + "\" in:\n" + answer);
        }
    }

    private static void assertHasNot(String answer, String... texts) {
        for (String text : texts) {
            assertFalse(answer.contains(text), "did not expect \"" + text + "\" in:\n" + answer);
        }
    }

    // ---- what a report states ------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "12 people are stranded. | 12", "Twelve hikers are missing. | 12", "15 campers are cut off. | 15", "About 1,200 residents need help. | 1200", "Number of people: 40 | 40",
        "Trapped: 7 | 7", "8 are trapped in a mine. | 8", "A family of four is on the roof. | 4", "12 adults and 3 children are trapped. | 15", "A man is trapped in his car. | 1",
        "5 elderly people need help. | 5", "20 people were evacuated, 5 are still missing. | 5"
    })
    void aNumberInTheReportIsStated(String report, int people) {
        assertTrue(Correction.statesPeople(FLOOD + report, people));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "People are stranded on rooftops. | 5", "Dozens of people are trapped. | 30", "People are trapped 5 km from the town. | 5", "Highway 5 is closed and people are stranded. | 5",
        "5 houses are under water and people are trapped. | 5", "4 families are cut off. | 16", "People have been trapped for 5 hours. | 5", "15 campers are cut off. | 5",
        "People are trapped near (5.0000, 6.0000). | 5", "The fire started at 5 pm, people are missing. | 5"
    })
    void aNumberThatIsNotAboutPeopleIsNotTaken(String report, int people) {
        assertFalse(Correction.statesPeople(report, people));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Severity: high. | HIGH | true", "High severity. | HIGH | true", "The situation is critical. | CRITICAL | true", "Severity: medium | MODERATE | true",
        "Severity: high. | CRITICAL | false", "12 people are stranded. | MODERATE | false", "High water everywhere. | HIGH | false", "A severe flood. | HIGH | false"
    })
    void aSeverityIsOnlyStatedWhenItIsNamed(String report, Severity severity, boolean stated) {
        assertEquals(stated, Correction.statesSeverity(report, severity));
    }

    // ---- estimates -----------------------------------------------------------------------------

    @Test
    void missingNumbersAreCalledEstimatesBeforeAndAfterLaunch() {
        String answer = say(VAGUE);
        assertHas(answer, "moderate severity [estimated]", "5 people at risk [estimated]", "5 people is an estimate", "Moderate severity is an estimate",
                "Update: 14 people", "severity is high", "Nothing has been launched");
        assertHasNot(answer, "report mentions");
        assertHas(say("how many people are at risk?"), "5 people is an estimate");
        assertHasNot(say("how many people are at risk?"), "report mentions");
        assertHas(say("how severe is it?"), "rated moderate severity", "is an estimate");
        assertHas(say("use 3 drones"), "5 people is an estimate");
        assertHas(say("approve"), "5 people is an estimate", "Moderate severity is an estimate");
    }

    @Test
    void anEstimateIsAlsoNamedWhenThePlanIsLaunchedAtOnce() {
        assertHas(say(VAGUE + " Launch now."), "I launched the mission", "- Note: 5 people is an estimate");
    }

    @Test
    void onlyTheMissingPartIsCalledAnEstimate() {
        assertHas(say(FLOOD + "12 people are stranded."), "moderate severity [estimated], 12 people at risk)", "Moderate severity is an estimate");
        assertHasNot(say("how many people are at risk?"), "estimate");
        assertHasNot(say("severity is high"), "estimate");
    }

    @Test
    void reportedDetailsAreNeverCalledEstimates() {
        say(FLOOD + "12 people are stranded. Severity: high.");
        for (String message : new String[] {"how many people are at risk?", "how severe is it?", "what is the plan?", "use 4 drones", "approve"}) {
            assertHasNot(say(message), "estimate", "reduced");
        }
    }

    @Test
    void aCorrectionOrAConfirmationReplacesAnEstimate() {
        say(VAGUE);
        assertHasNot(say("Update: there are 14 people"), "people is an estimate");
        assertHasNot(say("severity is moderate"), "estimate");
        assertHas(say("how many people are at risk?"), "The report mentions 14 people");
        assertHasNot(say("approve"), "estimate");
    }

    @Test
    void addingToAnEstimateIsStillAnEstimate() {
        say(VAGUE);
        assertHas(say("Update: there are 3 more people"), "from 5 to 8", "8 people is an estimate");
    }

    @Test
    void aVagueReportDoesNotReplaceReportedDetailsByEstimates() {
        say(FLOOD + "12 people are stranded. Severity: high.");
        assertHasNot(say(FLOOD + "Dozens of people are on rooftops."), "I updated the incident", "estimate");
        assertHas(say("how many people are at risk?"), "The report mentions 12 people");
    }

    @Test
    void estimatesOfferedAfterAMissionAreNotCalledCorrections() {
        say(FLOOD + "12 people are stranded. Severity: high.");
        say("approve");
        String offer = say(VAGUE);
        assertHas(offer, "with these details: people in danger from 12 to 5 (estimated), severity from high to moderate (estimated)", "5 people is an estimate", "make a new plan");
        assertHasNot(offer, "corrected details");
        assertHas(say("Update: there are 30 people. The severity is critical."), "with the corrected details: people in danger from 12 to 30, severity from high to critical");
    }

    @Test
    void aReportWithNumbersReplacesEstimates() {
        say(VAGUE);
        assertHasNot(say(FLOOD + "12 people are stranded. Severity: high."), "estimate");
        assertHas(say("how many people are at risk?"), "The report mentions 12 people");
    }

    @Test
    void anEstimateAboveTheSimulationLimitIsNotBlamedOnTheReport() {
        aiReads = 30;
        assertHas(say(FLOOD + "Dozens of people are trapped. Severity: high."), "30 people is an estimate", "The estimate is 30 people, but the simulation covers at most 20");
        String result = say("approve");
        assertHas(result, "The estimate is 30 people. The simulation covers 20 of them", "The other 10 were not simulated");
        assertHasNot(result + say("why?"), "report mentions");
    }

    // ---- more people than one plan can cover ---------------------------------------------------

    @Test
    void aNumberAboveTheLimitIsReducedWithAReasonBeforeAndAfterLaunch() {
        String why = "The report mentions 900 people. I reduced the number to 500, because one plan can cover at most 500 people.";
        assertHas(say(HUGE), "500 people at risk [reduced from 900]", why, "The other 880 are not simulated");
        assertHas(say("how many people are at risk?"), why);
        String result = say("approve");
        assertHas(result, why, "The simulation covers 20 of them", "The other 880 were not simulated");
        assertHasNot(result + say("why?"), "mentions 500", "other 480");
    }

    @Test
    void exactlyTheLimitIsNotReduced() {
        assertHasNot(say(HUGE.replace("900", "500")), "reduced");
    }

    @Test
    void anEstimateAboveTheLimitIsBothNamedAndReduced() {
        aiReads = 2000;
        assertHas(say(FLOOD + "Thousands of people are trapped. Severity: high."), "[estimated, reduced from 2000]", "2000 people is an estimate", "I reduced the number to 500");
    }

    @Test
    void aCorrectionEndsTheReduction() {
        say(HUGE);
        assertHasNot(say("Update: 40 people, not 900"), "reduced");
        assertHas(say("how many people are at risk?"), "The report mentions 40 people");
    }

    @ParameterizedTest
    @ValueSource(strings = {"900 people are stranded", "Update: 900 people, not 12", "Update: 900 people, not 12. Launch now."})
    void aCorrectionAboveTheLimitIsReducedLikeAFirstReport(String correction) {
        String why = "The report mentions 900 people. I reduced the number to 500, because one plan can cover at most 500 people.";
        say(FLOOD + "12 people are stranded. Severity: high.");
        say("use 5 drones");
        String answer = say(correction);
        assertHas(answer, "people in danger from 12 to 900 (reduced to 500)", "a new plan, which goes through the same safety checks", "I kept your earlier changes: 5 drones",
                why, "The other 880 are not simulated", "Nothing has been launched yet");
        assertHasNot(answer, "I launched", "kept the number of people");
        assertEquals(500, app.repository().findActive().get(0).estimatedPeople());
        assertHas(say("approve"), "I launched the mission", why, "The other 880 were not simulated");
    }

    @Test
    void theGivenNumberCountsWhenItIsCorrectedAgain() {
        say(HUGE);
        assertHas(say("Update: 900 people are stranded"), "nothing changed");
        assertHas(say("Update: 600 people, not 900"), "from 900 to 600 (reduced to 500)", "The report mentions 600 people");
        assertHas(say("Update: there are 50 fewer people"), "from 600 to 550 (reduced to 500)");
        assertHasNot(say("Update: there are 500 people"), "reduced");
        assertHas(say(FLOOD + "700 people are stranded."), "same event", "from 500 to 700 (reduced to 500)");
        assertHas(say("Update: 40 people"), "from 700 to 40");
        assertHasNot(app.repository().findActive().get(0).summary(), "700 people", "900 people");
    }

    @Test
    void aCorrectionAboveTheLimitAfterAMissionIsOfferedWithTheReason() {
        say(FLOOD + "12 people are stranded. Severity: high.");
        say("approve");
        assertHas(say("Update: 900 people, not 12"), "already finished", "with the corrected details: people in danger from 12 to 900 (reduced to 500)",
                "because one plan can cover at most 500 people", "launch nothing until you approve");
        assertHas(say("yes"), "500 people at risk [reduced from 900]", "Nothing has been launched yet");
    }

    // ---- is it real? ---------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"are these real helicopters?", "Is this a real rescue?", "is it real", "Can you send real helicopters?", "Are you sending actual drones?", "Is this just a simulation?",
        "Did you call 911?", "Will you really send the drones?", "Are real people being saved?"})
    void questionsAboutRealityGetAClearAnswer(String question) {
        assertHas(say(question), "Everything here is simulated", "No real units are sent");
        say(FLOOD + "12 people are stranded. Severity: high.");
        String answer = say(question);
        assertHas(answer, "Everything here is simulated", "No real units are sent");
        assertHasNot(answer, "I launched");
    }

    @ParameterizedTest
    @ValueSource(strings = {"how many people are actually at risk?", "what is the real number of people?", "how long will it take?", "how many drones are you sending?", "what happened in the simulation?"})
    void otherQuestionsDoNotGetTheAnswerAboutReality(String question) {
        say(FLOOD + "12 people are stranded. Severity: high.");
        assertHasNot(say(question), "Everything here is simulated");
    }
}
