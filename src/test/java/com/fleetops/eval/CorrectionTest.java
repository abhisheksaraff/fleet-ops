package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.LlmException;
import com.fleetops.ai.LlmRequest;
import com.fleetops.ai.MockLlmClient;
import com.fleetops.app.AppContext;
import com.fleetops.config.AppConfig;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.eval.Request.Kind;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Corrections to a report: what counts as one, and what a session does with it before and after a launch. */
class CorrectionTest {

    private static final String FLOOD = "Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.";
    private static final String WAITING = "Nothing has been launched yet";

    /** What the AI answers when it is asked to sort a message or to find a place; null for the offline AI's own answer. */
    private String aiAnswer;
    private final AppContext app = AppContext.create(TestData.mockConfig(AppConfig.MEMORY_DB_URL), TestData.CLOCK, real -> new LlmClient() {
        @Override
        public String name() {
            return real.name();
        }

        @Override
        public String complete(LlmRequest request) {
            boolean ours = request.user().contains("<place>") || request.user().contains("<message>");
            return ours && aiAnswer != null ? aiAnswer : real.complete(request);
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

    /** The one incident that still needs something. */
    private Incident current() {
        List<Incident> active = app.repository().findActive();
        assertEquals(1, active.size(), active.toString());
        return active.get(0);
    }

    private static Request read(String message) {
        return new MessageReader(new MockLlmClient(request -> {
            throw new LlmException("no connection", true);
        })).read(message, "a plan is waiting for approval.");
    }

    // ---- what counts as a correction -----------------------------------------------------------

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Update: there are actually 30 people, not 12 | 30", "There are 30 people, not 12. | 30", "30 people are stranded | 30",
        "Sorry, I meant thirty people | 30", "Correction: the number of people is 30 | 30", "It went from 12 to 30 people | 30",
        "Actually only one person is trapped | 1", "Can you change it to 25 people? | 25", "Update: 30 people, including 5 children | 30",
        "We now have 1,200 people stranded | 1200", "Update: twenty-five people are trapped in the flood | 25", "Actually nobody people | 0"
    })
    void theNumberOfPeopleIsRead(String message, int people) {
        Request r = read(message);
        assertEquals(Kind.CORRECTION, r.kind());
        assertEquals(people, r.correction().people().orElseThrow());
        assertFalse(r.correction().morePeople());
        assertFalse(r.launch());
    }

    @ParameterizedTest
    @CsvSource({"5 more people are trapped, 5", "Update: 3 fewer people, -3"})
    void moreAndFewerPeopleAreRelative(String message, int people) {
        Request r = read(message);
        assertTrue(r.correction().morePeople());
        assertEquals(people, r.correction().people().orElseThrow());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"It's a fire, not a flood | FIRE", "Actually it is an earthquake | EARTHQUAKE", "Correction: wildfire instead of flood | FIRE"})
    void theTypeIsRead(String message, IncidentType type) {
        assertEquals(type, read(message).correction().type().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"The location is wrong, it's in Banff", "It's in Banff, not Canmore", "Change the location to Banff", "Update: it is near Banff."})
    void thePlaceIsRead(String message) {
        assertEquals("Banff", read(message).correction().place().orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Correction: the location is 51.1784, -115.5708", "Update: it is at 51.1784 N, 115.5708 W, not 51.0884, -115.3479"})
    void coordinatesAreRead(String message) {
        assertEquals(51.1784, read(message).correction().point().orElseThrow().lat());
        assertEquals(-115.5708, read(message).correction().point().orElseThrow().lon());
    }

    @ParameterizedTest
    @ValueSource(strings = {"How many people are in danger?", "What if there are 30 people?", "Are there 30 people?", "If there are 30 people, is that enough?",
            "use 3 drones, not 2", "use spiral, not lawnmower", "Actually, use 4 drones", "Actually, cancel the flood mission", "approve",
            "Each helicopter carries 4 people", "Were 12 people rescued?", "The mayor said \"there are 30 people, not 12\"",
            "There is also a fire in Banff (51.1784, -115.5708), 5 people trapped", "Wildfire near Jasper (52.8737, -118.0814). 5 people are trapped."})
    void otherMessagesAreNotCorrections(String message) {
        assertNotEquals(Kind.CORRECTION, read(message).kind());
    }

    // ---- before launch -------------------------------------------------------------------------

    @Test
    void aNewNumberOfPeopleUpdatesTheIncidentAndPlansAgain() {
        say(FLOOD);
        assertHas(say("Update: there are actually 30 people, not 12"), "people in danger from 12 to 30", "same safety checks", "The plan:",
                "mentions 30 people, but the simulation covers at most 20", WAITING);
        assertEquals(30, current().estimatedPeople());
        assertEquals(IncidentState.PLANNED, current().state());
        assertHas(say("How many people are in danger?"), "30 people");
        assertHas(say("approve"), "The report mentions 30 people", "all 20");
        assertEquals(IncidentState.COMPLETED, app.repository().findAll().get(0).state());
    }

    @Test
    void theNewPlanFollowsTheNewFacts() {
        say(FLOOD);
        assertHas(say("Update: only 3 people are stranded, not 12"), "from 12 to 3", "- 1 helicopter to pick people up");
        assertHas(say("2 more people are trapped"), "from 3 to 5", "- 2 helicopters to pick people up");
    }

    @Test
    void aNewTypeGivesANewTitle() {
        say(FLOOD);
        assertHas(say("It's a fire, not a flood"), "type from flood to fire", WAITING);
        assertEquals(IncidentType.FIRE, current().type());
        assertEquals("Fire near Canmore, Alberta", current().title());
    }

    @Test
    void newCoordinatesMoveTheIncidentAndTheFleet() {
        say(FLOOD);
        assertHas(say("Correction: the location is 52.8737, -118.0814"), "location from (51.0884, -115.3479) to (52.8737, -118.0814)", "moved the fleet", WAITING);
        assertEquals(52.8737, current().area().center().lat());
        assertHas(say("approve"), "All 12 people");
    }

    @Test
    void aPlaceInWordsIsLookedUpByTheAi() {
        say(FLOOD);
        aiAnswer = "{\"latitude\": 51.1784, \"longitude\": -115.5708}";
        assertHas(say("It's in Banff, not Canmore"), "to (51.1784, -115.5708)", WAITING);
        assertEquals("Flood near Banff", current().title());
        aiAnswer = "{\"latitude\": 51.0884, \"longitude\": -115.3479}";
        assertHas(say("Sorry, it's in Canmore, not Banff"), "to (51.0884, -115.3479)");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"latitude\": null, \"longitude\": null}", "{\"latitude\": 510, \"longitude\": 3}", "{\"latitude\": 0, \"longitude\": 0}", "no idea"})
    void anUnknownPlaceChangesNothingAndAsksForCoordinates(String answer) {
        say(FLOOD);
        aiAnswer = answer;
        assertHas(say("It's in Banff, not Canmore"), "couldn't find out where \"Banff\" is", "coordinates", "still waiting");
        assertEquals(TestData.CANMORE, current().area().center());
    }

    @Test
    void theAiCanRecogniseACorrectionButNotLaunch() {
        say(FLOOD);
        aiAnswer = "{\"action\": \"correct\", \"people\": 30}";
        assertHas(say("the head count was off, make that thirty souls"), "from 12 to 30", WAITING);
        assertEquals(IncidentState.PLANNED, current().state());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Actually there are 30 people, not 12. Launch now.", "Approve, but there are 30 people, not 12"})
    void aCorrectionNeverLaunches(String message) {
        say(FLOOD);
        assertHas(say(message), "from 12 to 30", WAITING, "I did not launch, because the details of the incident changed");
        assertEquals(IncidentState.PLANNED, current().state());
    }

    @Test
    void aChangeInTheSameMessageIsAppliedThroughTheSameChecks() {
        say(FLOOD);
        assertHas(say("Actually there are 30 people, not 12. Use 8 drones."), "from 12 to 30", "Only 6 drones are ready on the rover; 8 were requested", WAITING);
    }

    @Test
    void earlierChangesToThePlanAreNotLostSilently() {
        say(FLOOD);
        say("use 5 drones");
        assertHas(say("Update: 30 people, not 12"), "are not part of the new one, so please repeat them");
    }

    @Test
    void aCorrectedPlaceTheFleetCannotWorkAtIsRefused() {
        say(FLOOD);
        assertHas(say("Correction: the location is -89.9990, 10.0000"), "could not make a plan");
        assertEquals(IncidentState.VERIFIED, current().state());
        assertHas(say("Correction: the location is 51.0884, -115.3479"), "The plan:", WAITING);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Update: 0 people are stranded | nobody to rescue", "Update: 900 people are stranded | at most 500 people", "Update: -4 people | must be a whole number",
        "Update: the location is 95.5000, 10.0000 | not a place on the map", "Actually it's a tornado, not a flood | only plan for floods",
        "Update: 20 people. Sorry, 25 people. | one number", "Update: there are 12 people | nothing changed"
    })
    void unusableCorrectionsAreExplainedAndKeepThePlan(String message, String reason) {
        say(FLOOD);
        assertHas(say(message), reason, "still waiting");
        assertEquals(12, current().estimatedPeople());
        assertEquals(IncidentState.PLANNED, current().state());
    }

    @Test
    void afterACancelACorrectionPlansAgain() {
        say(FLOOD);
        say("cancel");
        assertHas(say("there are 30 people, not 12"), "from 12 to 30", WAITING);
        assertEquals(IncidentState.PLANNED, current().state());
    }

    // ---- a report sent again -------------------------------------------------------------------

    @Test
    void aResentReportWithOtherNumbersUpdatesThePendingIncident() {
        say(FLOOD);
        assertHas(say("Flood in Canmore, Alberta (51.0884, -115.3479). 30 people are stranded. Severity: high. Launch now."),
                "same event", "people in danger from 12 to 30", WAITING, "I did not launch");
        assertEquals(30, current().estimatedPeople());
        assertHas(say(FLOOD), "from 30 to 12");
        assertEquals(12, current().estimatedPeople());
    }

    @Test
    void aResentReportWithAMarkerIsACorrectionToo() {
        say(FLOOD);
        assertHas(say("Update: Flood in Canmore, Alberta (51.0884, -115.3479). 30 people are stranded."), "from 12 to 30", WAITING);
        assertEquals(30, current().estimatedPeople());
    }

    @Test
    void aMarkedReportOfAnotherIncidentIsStillANewReport() {
        say(FLOOD);
        assertHas(say("Update: Wildfire near Jasper, Alberta (52.8737, -118.0814). 5 people are trapped."), "I cancelled the plan", "The report checks out");
    }

    // ---- after launch --------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"Update: there are actually 30 people, not 12", "Flood in Canmore, Alberta (51.0884, -115.3479). 30 people are stranded. Launch now."})
    void afterLaunchANewMissionIsOfferedAndStillNeedsApproval(String correction) {
        say(FLOOD);
        say("approve");
        assertHas(say(correction), "already finished", "All 12 people", "people in danger from 12 to 30", "make a new plan");
        assertHas(say("yes"), "a new mission", "30 people at risk", WAITING);
        assertEquals(30, current().estimatedPeople());
        assertEquals(IncidentState.PLANNED, current().state());
        assertHas(say("approve"), "The report mentions 30 people");
        assertEquals(2, app.repository().findByState(IncidentState.COMPLETED).size());
    }

    @Test
    void correctionsAfterLaunchAddUp() {
        say(FLOOD);
        say("approve");
        say("there are 18 people, not 12");
        assertHas(say("And it's a fire, not a flood"), "from 12 to 18", "from flood to fire");
        assertHas(say("make a new plan"), "Fire near Canmore", "18 people");
    }

    @Test
    void theOfferCanBeTurnedDown() {
        say(FLOOD);
        say("approve");
        say("there are 30 people, not 12");
        assertHas(say("no"), "won't plan a new mission");
        assertHas(say("approve"), "already finished");
    }

    @Test
    void aStoppedMissionCanBePlannedAgainWithCorrectedDetails() {
        say(FLOOD);
        say("launch, but stop after 10 minutes");
        assertHas(say("there are 15 people, not 12"), "stopped early", "from 12 to 15", "make a new plan");
        assertHas(say("make a new plan"), "15 people", WAITING);
        assertEquals(15, current().estimatedPeople());
    }
}
