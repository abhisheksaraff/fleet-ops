package com.fleetops.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.app.AppContext;
import com.fleetops.app.FleetLayout;
import com.fleetops.app.SimulationRig;
import com.fleetops.debrief.Debrief;
import com.fleetops.domain.fleet.Unit;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.intel.TaskReports;
import com.fleetops.intel.TaskReports.Submission.Status;
import com.fleetops.mission.Mission;
import com.fleetops.mission.MissionControl;
import com.fleetops.mission.MissionException;
import com.fleetops.mission.MissionReport;
import com.fleetops.mission.MissionStatus;
import com.fleetops.plan.MissionPlan;
import com.fleetops.plan.PlanningException;
import com.fleetops.strategy.SearchStrategies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A report goes through the real application, from text to debrief, with only the AI replaced by the offline one. */
class RescueFlowTest {

    private static final String REPORT = "Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.";
    private static final long MAX_TICKS = 20_000;

    private AppContext app;
    private Incident incident;
    private SimulationRig rig;
    private MissionControl control;

    @BeforeEach
    void reportAnIncident() {
        app = TestData.mockApp();
        TaskReports.Submission submission = submit(REPORT);
        assertEquals(Status.VERIFIED, submission.status(), submission.reason());
        incident = submission.incident().orElseThrow();
        rig = SimulationRig.create(app, FleetLayout.DEFAULT, incident.area().center().offsetByKm(-30, 0), 42);
        control = rig.control();
    }

    @AfterEach
    void close() {
        app.shutdown();
    }

    private TaskReports.Submission submit(String text) {
        return TaskReports.submit(app.intelligence(), app.repository(), text, TestData.NOW);
    }

    private IncidentState storedState() {
        return app.repository().findById(incident.id().orElseThrow()).orElseThrow().state();
    }

    private void assertEveryUnitIsHomeAndIdle() {
        for (Unit unit : rig.fleet().units()) {
            assertTrue(unit.isAvailable(), unit.toString());
            assertTrue(unit.position().distanceKmTo(rig.depot()) < 0.01, unit + " is not at the depot");
        }
    }

    @Test
    void aReportIsPlannedApprovedCarriedOutAndDebriefed() {
        assertEquals(12, incident.estimatedPeople());

        MissionPlan plan = control.plan(incident);
        assertEquals(IncidentState.PLANNED, storedState());
        assertTrue(control.missions().isEmpty(), "nothing may start before approval");

        Mission mission = control.launch(plan);
        assertEquals(IncidentState.IN_PROGRESS, storedState());
        control.runUntilSettled(MAX_TICKS);

        MissionReport report = mission.report().orElseThrow();
        assertEquals(MissionStatus.COMPLETED, report.status());
        assertEquals(12, report.people());
        assertEquals(12, report.rescued());
        assertEquals(IncidentState.COMPLETED, storedState());
        assertEveryUnitIsHomeAndIdle();

        Debrief debrief = app.debriefer().debrief(report);
        assertFalse(debrief.summary().isBlank());
    }

    @Test
    void theOperatorCanChangeThePlanBeforeApproval() {
        MissionPlan original = control.plan(incident);
        MissionPlan changed = control.revise(original, 5, SearchStrategies.SPIRAL, 1, 0);
        assertEquals(5, changed.decision().drones());
        assertEquals("spiral", changed.decision().strategy().name());
        assertEquals(0, changed.robodogs().size());

        Mission mission = control.launch(changed);
        control.runUntilSettled(MAX_TICKS);
        MissionReport report = mission.report().orElseThrow();
        assertEquals(5, report.drones());
        assertEquals(1, report.helicopters());
        assertFalse(report.operatorChange().isBlank());
    }

    @Test
    void askingForMoreDronesThanThereAreIsCappedWithAReason() {
        MissionPlan changed = control.revise(control.plan(incident), 20, SearchStrategies.LAWNMOWER, 2, 1);
        assertEquals(6, changed.decision().drones());
        assertTrue(changed.notes().stream().anyMatch(note -> note.contains("ready")), changed.notes().toString());
    }

    @ParameterizedTest
    @CsvSource({"0, 1, 1", "-3, 1, 1", "2, 0, 1", "2, 3, 1", "2, 1, -1", "2, 1, 3"})
    void anImpossibleChangeIsRefusedAndTheOldPlanStillWorks(int drones, int helicopters, int robodogs) {
        MissionPlan plan = control.plan(incident);
        assertThrows(PlanningException.class, () -> control.revise(plan, drones, SearchStrategies.LAWNMOWER, helicopters, robodogs));
        assertEquals(IncidentState.PLANNED, storedState());
        assertEquals(MissionStatus.RUNNING, control.launch(plan).status());
    }

    @Test
    void aCancelledPlanCannotBeLaunchedButTheIncidentCanBePlannedAgain() {
        MissionPlan plan = control.plan(incident);
        control.cancelPlan(plan);
        assertEquals(IncidentState.VERIFIED, storedState());
        assertThrows(MissionException.class, () -> control.launch(plan));
        assertThrows(MissionException.class, () -> control.cancelPlan(plan));
        control.plan(incident);
        assertEquals(IncidentState.PLANNED, storedState());
    }

    @Test
    void theSamePlanCannotBeLaunchedOrPlannedTwice() {
        MissionPlan plan = control.plan(incident);
        assertThrows(MissionException.class, () -> control.plan(incident));
        control.launch(plan);
        assertThrows(MissionException.class, () -> control.launch(plan));
        assertThrows(MissionException.class, () -> control.revise(plan, 2, SearchStrategies.SPIRAL, 1));
        assertEquals(1, control.missions().size());
    }

    @Test
    void anAbortedMissionBringsEveryUnitHome() {
        Mission mission = control.launch(control.plan(incident));
        control.runUntilSettled(45 * 60); // the rover needs about 43 minutes to arrive
        assertFalse(mission.isFinished());
        control.abort(mission, "the dam may break");
        control.runUntilSettled(MAX_TICKS);

        MissionReport report = mission.report().orElseThrow();
        assertEquals(MissionStatus.ABORTED, report.status());
        assertTrue(report.rescued() < report.people());
        assertEquals("the dam may break", mission.abortReason().orElseThrow());
        assertEquals(IncidentState.VERIFIED, storedState());
        assertEveryUnitIsHomeAndIdle();
    }

    @Test
    void abortingAFinishedMissionChangesNothing() {
        Mission mission = control.launch(control.plan(incident));
        control.runUntilSettled(MAX_TICKS);
        MissionReport before = mission.report().orElseThrow();
        control.abort(mission, "too late");
        assertEquals(before, mission.report().orElseThrow());
        assertEquals(MissionStatus.COMPLETED, mission.status());
    }

    @Test
    void aSecondReportOfTheSameEventIsNotPlannedTwice() {
        TaskReports.Submission second = submit("Flooding near Canmore (51.0900, -115.3500), 10 people on rooftops.");
        assertEquals(Status.DUPLICATE, second.status(), second.reason());
        assertFalse(second.usable());
        assertThrows(MissionException.class, () -> control.plan(second.incident().orElseThrow()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Flood drill in Canmore (51.0884, -115.3479), 10 people take part.",
        "Flood somewhere in the mountains, 10 people are stranded."
    })
    void aReportThatCannotBeUsedIsRejectedWithAReason(String text) {
        TaskReports.Submission result = submit(text);
        assertEquals(Status.REJECTED, result.status());
        assertFalse(result.reason().isBlank());
        assertTrue(result.incident().isEmpty());
    }
}
