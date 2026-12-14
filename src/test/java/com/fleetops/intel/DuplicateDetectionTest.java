package com.fleetops.intel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.LlmException;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.domain.incident.Severity;
import com.fleetops.intel.TaskReports.Submission;
import com.fleetops.intel.TaskReports.Submission.Status;
import com.fleetops.news.DemoNewsSource;
import com.fleetops.repository.InMemoryIncidentRepository;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Covers IntelligenceService and TaskReports.submit with a stand-in for the AI's judgement. */
class DuplicateDetectionTest {

    private final InMemoryIncidentRepository repository = new InMemoryIncidentRepository();
    private Assessment next = assessment(IncidentType.FLOOD, TestData.CANMORE, 0.9, 10);
    private final IntelligenceService service = new IntelligenceService(new DemoNewsSource(TestData.CLOCK), item -> {
        if (next == null) {
            throw new LlmException("no connection", true);
        }
        return next;
    }, repository, IntelligenceService.Settings.defaults(), TestData.CLOCK);

    private static Assessment assessment(IncidentType type, GeoPoint place, double confidence, int people) {
        return new Assessment(true, confidence, type, "An incident", "Summary", "Canmore", Optional.ofNullable(place), 1.5,
                Severity.MODERATE, people, "");
    }

    private Submission submit(String text, Assessment judgement) {
        next = judgement;
        return TaskReports.submit(service, repository, text, TestData.NOW);
    }

    private Submission submitFlood(String text, GeoPoint place) {
        return submit(text, assessment(IncidentType.FLOOD, place, 0.9, 10));
    }

    @Test
    void aNewReportIsStoredAsVerified() {
        Submission result = submitFlood("first report", TestData.CANMORE);
        assertEquals(Status.VERIFIED, result.status());
        assertTrue(result.usable());
        assertEquals(IncidentState.VERIFIED, repository.findAll().get(0).state());
    }

    @ParameterizedTest
    @CsvSource({"0, DUPLICATE", "4.9, DUPLICATE", "5.1, VERIFIED", "50, VERIFIED"})
    void theSameKindOfIncidentWithin5KmIsTheSameEvent(double km, Status expected) {
        submitFlood("first report", TestData.CANMORE);
        assertEquals(expected, submitFlood("second report", TestData.CANMORE.offsetByKm(km, 0)).status());
    }

    @Test
    void aDifferentKindOfIncidentAtTheSamePlaceIsNotADuplicate() {
        submitFlood("first report", TestData.CANMORE);
        assertEquals(Status.VERIFIED, submit("second report", assessment(IncidentType.FIRE, TestData.CANMORE, 0.9, 10)).status());
    }

    @Test
    void theAnswerNamesTheOriginalIncident() {
        submitFlood("first report", TestData.CANMORE);
        Submission duplicate = submitFlood("second report", TestData.CANMORE);
        assertTrue(duplicate.reason().contains("same event as incident #1"), duplicate.reason());
        assertEquals(IncidentState.DUPLICATE, duplicate.incident().orElseThrow().state());
    }

    @Test
    void aFinishedIncidentDoesNotHideANewOneAtTheSamePlace() {
        Incident first = submitFlood("first report", TestData.CANMORE).incident().orElseThrow();
        first.plan();
        first.start();
        first.complete();
        assertEquals(Status.VERIFIED, submitFlood("second report", TestData.CANMORE).status());
    }

    @Test
    void theSameTextCanBeUsedAgainUntilItIsPlanned() {
        Incident first = submitFlood("same text", TestData.CANMORE).incident().orElseThrow();
        Submission again = submitFlood("same text", TestData.CANMORE);
        assertEquals(Status.VERIFIED, again.status());
        assertSame(first, again.incident().orElseThrow());

        first.plan();
        Submission planned = submitFlood("same text", TestData.CANMORE);
        assertEquals(Status.DUPLICATE, planned.status());
        assertEquals(1, repository.findAll().size());
    }

    @ParameterizedTest
    @CsvSource({"0.60, VERIFIED", "0.59, REJECTED", "0, REJECTED"})
    void theAiMustBeSureEnough(double confidence, Status expected) {
        assertEquals(expected, submit("report", assessment(IncidentType.FLOOD, TestData.CANMORE, confidence, 10)).status());
    }

    @Test
    void aReportWithoutAPlaceOrWithoutPeopleIsRejected() {
        assertTrue(submit("no place", assessment(IncidentType.FLOOD, null, 0.9, 10)).reason().contains("location"));
        assertTrue(submit("no people", assessment(IncidentType.FLOOD, TestData.CANMORE, 0.9, 0)).reason().contains("nobody"));
        assertTrue(repository.findAll().isEmpty());
        assertEquals(2, service.reviewLog().entries().size());
    }

    @Test
    void anAiFailureNeverLooksLikeARejectedReport() {
        assertEquals(Status.FAILED, submit("report", null).status());
        Submission second = submit("report", null);
        assertEquals(Status.FAILED, second.status());
        assertTrue(second.reason().contains("analysis failed 2 times"), second.reason());
        assertTrue(repository.findAll().isEmpty());
        assertEquals(1, service.reviewLog().entries().size(), "scans must still skip it");
        assertEquals(Status.VERIFIED, submitFlood("report", TestData.CANMORE).status(), "sending it again later must work");
    }

    @Test
    void aSuccessClearsEarlierFailures() {
        submit("report", null);
        assertEquals(Status.VERIFIED, submitFlood("report", TestData.CANMORE).status());
    }
}
