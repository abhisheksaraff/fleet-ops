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
import com.fleetops.domain.fleet.UnitType;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.domain.incident.Severity;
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

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "The severity is critical | CRITICAL", "Severity: low | LOW", "Update: it's critical, not high | CRITICAL", "Sorry, low, not high | LOW",
        "Change the severity from high to medium | MODERATE", "Actually it's a low severity flood | LOW", "Correction: the situation is now critical | CRITICAL"
    })
    void theSeverityIsRead(String message, Severity severity) {
        Request r = read(message);
        assertEquals(Kind.CORRECTION, r.kind());
        assertEquals(severity, r.correction().severity().orElseThrow());
        assertEquals(List.of(), r.problems());
    }

    @ParameterizedTest
    @ValueSource(strings = {"How severe is it?", "Is the severity high?", "What if the severity were critical?", "The water is high"})
    void otherTalkAboutSeverityIsNotACorrection(String message) {
        assertNotEquals(Kind.CORRECTION, read(message).kind());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Update: 30 people, not 12. The bridge is closed. | The bridge is closed", "Update: 30 people, including 5 children | including 5 children",
        "Update: there are 30 people, and the road is blocked | the road is blocked", "Update: 30 people, and 4 were already rescued | 4 were already rescued",
        "Update: the area is 10 km wide and there are 30 people | the area is 10 km wide", "The location is wrong. There are 30 people. | The location is wrong",
        "Update: 30 people with 6 injured | with 6 injured"
    })
    void partsThatCannotBeUsedAreNamed(String message, String unused) {
        Request r = read(message);
        assertEquals(30, r.correction().people().orElseThrow());
        assertEquals(1, r.problems().size(), r.problems().toString());
        assertHas(r.problems().get(0), "\"" + unused + "\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Update: there are actually 30 people, not 12", "Sorry, my mistake. There are 30 people in Canmore, Alberta, not 12.", "I was wrong about the number. It's 30 people.",
            "Actually there are 30 people, not 12. Use 5 drones and 2 helicopters, and the spiral pattern.", "Correction: 1,200 people at 51.1784, -115.5708, and it's a fire, not a flood",
            "The report is wrong: there are 30 people and the severity is critical."})
    void nothingIsNamedWhenEverythingWasUsed(String message) {
        assertEquals(List.of(), read(message).problems());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Actually it's a fire or an earthquake | more than one type", "Update: it's in Banff or in Jasper | more than one place",
        "Update: 51.1784, -115.5708 or 52.8737, -118.0814 | more than one pair of coordinates", "Update: the severity is high. The severity is low. | more than one severity",
        "Correction: the severity is extreme | only know four levels", "Update: the situation is worse than reported | only know four levels"
    })
    void unclearDetailsAreNotGuessed(String message, String reason) {
        Request r = read(message);
        assertTrue(r.correction().isEmpty(), r.correction().toString());
        assertHas(r.problems().get(0), reason);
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
    void aNewSeverityUpdatesTheIncidentAndPlansAgain() {
        say(FLOOD);
        assertHas(say("Update: it's critical, not high"), "severity from high to critical", "- 4 drones to search", WAITING);
        assertEquals(Severity.CRITICAL, current().severity());
        assertHas(current().summary(), "critical severity");
        assertFalse(current().summary().contains("high"), current().summary());
        assertHas(say("How severe is it?"), "critical severity");
        assertHas(say("The severity is low. Launch."), "from critical to low", WAITING, "I did not launch");
    }

    @Test
    void theAiCanReadSeverityAndNameWhatItCouldNotUse() {
        say(FLOOD);
        aiAnswer = "{\"action\": \"correct\", \"severity\": \"critical\", \"unused\": \"the dam broke\"}";
        assertHas(say("worst case now, the dam broke"), "from high to critical", "I didn't use this part of your message: \"the dam broke\"", WAITING);
        aiAnswer = "{\"action\": \"correct\", \"people\": 14, \"unused\": \"invented words\"}";
        assertFalse(say("fourteen souls in all").contains("invented words"));
        aiAnswer = "{\"action\": \"correct\", \"people\": 12.5}";
        assertHas(say("twelve and a half souls"), "must be a whole number", "still waiting");
    }

    @Test
    void earlierChangesToThePlanAreAppliedAgain() {
        say(FLOOD);
        say("use 5 drones and the spiral pattern");
        say("no robodogs");
        assertHas(say("Update: 30 people, not 12"), "I kept your earlier changes: 5 drones, no robodogs, the spiral pattern", "- 5 drones", "spiral pattern",
                "- no robodogs", WAITING);
        assertHas(say("The severity is critical"), "I kept your earlier changes: 5 drones", "- 5 drones");
    }

    @Test
    void relativeChangesKeepTheNumberTheyGaveAndLimitsStayLimits() {
        say(FLOOD);
        say("2 more drones");
        assertHas(say("The severity is critical"), "I kept your earlier changes: 5 drones", "- 5 drones");
        say("use at most 3 drones");
        assertHas(say("The severity is high"), "at most 3 drones", "- 3 drones");
        assertHas(say("The severity is low"), "at most 3 drones", "- 1 drone ");
    }

    @Test
    void aLimitThatAlreadyFitIsRememberedToo() {
        say(FLOOD);
        assertHas(say("use at most 3 drones"), "already fits");
        assertHas(say("The severity is critical"), "I kept your earlier changes: at most 3 drones", "- 3 drones");
    }

    @Test
    void newChangesInTheCorrectionComeAfterTheEarlierOnes() {
        say(FLOOD);
        say("use 4 drones and 1 helicopter");
        assertHas(say("Actually there are 22 people. Use 2 more drones."), "I kept your earlier changes: 4 drones, 1 helicopter", "drones from 4 to 6");
        assertHas(say("Actually there are 23 people. Use 3 helicopters."), "6 drones, 1 helicopter", "Only 2 helicopters are ready; 3 were requested", "- 1 helicopter");
    }

    private void drain(UnitType type, int units) {
        session.fleet().units().stream().filter(u -> u.type() == type).limit(units).forEach(u -> u.consumeBattery(80));
    }

    @Test
    void aChangeThatNoLongerFitsIsNamedWithTheReasonAndTheOthersStay() {
        say(FLOOD);
        say("use 5 drones, 2 helicopters and the spiral pattern");
        drain(UnitType.DRONE, 2);
        assertHas(say("Update: 30 people, not 12"), "I kept your earlier changes: 2 helicopters, the spiral pattern", "I couldn't keep 5 drones, so the new plan has 4 drones",
                "Only 4 drones are ready on the rover; 5 were requested", "- 4 drones", WAITING);
    }

    @Test
    void aChangeThatIsRefusedIsNamedWithTheReason() {
        say(FLOOD);
        say("use 4 drones and 2 robodogs");
        drain(UnitType.ROBODOG, 2);
        assertHas(say("Update: 30 people, not 12"), "I kept your earlier changes: 4 drones", "I couldn't keep 2 robodogs. Only 0 robodogs are ready; 2 were requested", "- 4 drones",
                "- no robodogs", WAITING);
    }

    @Test
    void changesSurviveAPlaceThatCannotBePlanned() {
        say(FLOOD);
        say("use 5 drones");
        assertHas(say("Correction: the location is -89.9990, 10.0000. Use 1 helicopter."), "could not make a plan", "I'll use your changes (5 drones, 1 helicopter)");
        assertHas(say("Correction: the location is 51.0884, -115.3479"), "I kept your earlier changes: 5 drones, 1 helicopter", "- 5 drones", "- 1 helicopter");
    }

    @Test
    void changesAreDroppedWithACancelledPlanAndNotUsedForAnotherIncident() {
        say(FLOOD);
        say("use 5 drones");
        assertHas(say("cancel"), "The changes you made to it are dropped too");
        assertHas(say("there are 13 people, not 12"), "- 3 drones");
        say("use 5 drones");
        assertHas(say("Wildfire near Jasper, Alberta (52.8737, -118.0814). 5 people are trapped. Severity: high."), "- 3 drones");
        assertHas(say("there are 6 people, not 5"), "- 3 drones");
    }

    @Test
    void aChangeNextToAnUnusableCorrectionIsStillMade() {
        say(FLOOD);
        assertHas(say("Update: 900 people are stranded. Use 5 drones. Launch."), "at most 500 people", "drones from 3 to 5", WAITING, "I did not launch");
        assertEquals(IncidentState.PLANNED, current().state());
    }

    @Test
    void aTimeLimitInACorrectionIsNotLostSilently() {
        say(FLOOD);
        assertHas(say("Actually 30 people, not 12. Launch, but stop after 60 minutes."), "I did not launch", "launch, but stop after 60 minutes");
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
    void aResentReportCanChangeTheSeverityAndKeepsThePlanChanges() {
        say(FLOOD);
        say("use 5 drones");
        assertHas(say("Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: critical."), "severity from high to critical",
                "I kept your earlier changes: 5 drones", WAITING);
        assertHas(say("Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded."), "no new number of people, severity or coordinates", "- 5 drones");
        assertEquals(Severity.CRITICAL, current().severity());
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
    void theNewMissionKeepsTheChangesToThePlan() {
        say(FLOOD);
        say("use 5 drones");
        say("approve");
        assertHas(say("Actually it was critical, not high, and use 1 helicopter"), "severity from high to critical", "your changes to the plan: 5 drones, 1 helicopter");
        assertHas(say("yes"), "critical severity", "I kept your earlier changes: 5 drones, 1 helicopter", "- 5 drones", "- 1 helicopter", WAITING);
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
