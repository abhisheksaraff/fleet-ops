package com.fleetops.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.fleet.Drone;
import com.fleetops.domain.fleet.Fleet;
import com.fleetops.domain.fleet.Robodog;
import com.fleetops.domain.fleet.Unit;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.Incident;
import com.fleetops.safety.VerifiedCommand;
import com.fleetops.strategy.SearchStrategies;
import com.fleetops.strategy.SearchStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The limits a plan is held to: what is ready, what the batteries allow and how far the rover can go. */
class PlanCompilerTest {

    private static final GeoPoint DEPOT = TestData.CANMORE.offsetByKm(-30, 0);

    private final PlanCompiler compiler = new PlanCompiler();

    private static ResponseDecision decision(int drones, int helicopters, int robodogs) {
        return decision(drones, helicopters, robodogs, SearchStrategies.LAWNMOWER);
    }

    private static ResponseDecision decision(int drones, int helicopters, int robodogs, SearchStrategy pattern) {
        return new ResponseDecision(drones, pattern, helicopters, robodogs, "test", "test");
    }

    private static boolean hasNote(MissionPlan plan, String text) {
        return plan.notes().stream().anyMatch(note -> note.contains(text));
    }

    @ParameterizedTest
    @CsvSource({"lawnmower", "spiral"})
    void aPossibleRequestIsPlannedExactlyAsAsked(String pattern) {
        Incident incident = TestData.verified(TestData.flood());
        MissionPlan plan = compiler.compile(incident, decision(3, 2, 1, SearchStrategies.parse(pattern)), TestData.fleet(DEPOT, 6, 2, 2));
        assertEquals(3, plan.drones().size());
        assertEquals(1, plan.robodogs().size());
        assertEquals(pattern, plan.decision().strategy().name());
        assertTrue(plan.notes().isEmpty(), plan.notes().toString());
    }

    @Test
    void everyMovementGoesThroughTheSafetyGate() {
        MissionPlan plan = compiler.compile(TestData.verified(TestData.flood()), decision(2, 1, 1), TestData.fleet(DEPOT, 6, 2, 2));
        assertTrue(plan.commands().stream()
                .filter(command -> !command.route().isEmpty())
                .allMatch(VerifiedCommand.class::isInstance));
    }

    @Test
    void moreDronesThanAreReadyIsReducedWithAReason() {
        MissionPlan plan = compiler.compile(TestData.verified(TestData.flood()), decision(8, 1, 0), TestData.fleet(DEPOT, 6, 2, 2));
        assertEquals(6, plan.decision().drones());
        assertTrue(hasNote(plan, "Only 6 drone(s) are ready"), plan.notes().toString());
    }

    @Test
    void moreDronesThanPartsOfTheSquareIsReducedWithAReason() {
        MissionPlan plan = compiler.compile(TestData.verified(TestData.flood()), decision(10, 1, 0), TestData.fleet(DEPOT, 10, 0, 1));
        assertEquals(AreaGrid.MAX_CELLS, plan.decision().drones());
        assertTrue(hasNote(plan, "reduced to 9"), plan.notes().toString());
    }

    @Test
    void tooFewDronesForALargeAreaIsRaisedWithAReason() {
        Incident large = TestData.verified(TestData.incident(TestData.CANMORE, 3.0));
        MissionPlan plan = compiler.compile(large, decision(1, 1, 0), TestData.fleet(DEPOT, 6, 2, 2));
        assertTrue(plan.decision().drones() > 1);
        assertEquals(plan.decision().drones(), plan.minDrones());
        assertTrue(hasNote(plan, "Raised the number of drones from 1"), plan.notes().toString());
    }

    @Test
    void anAreaTheBatteriesCannotCoverIsRefused() {
        Incident huge = TestData.verified(TestData.incident(TestData.CANMORE, 12.0));
        PlanningException e = assertThrows(PlanningException.class,
                () -> compiler.compile(huge, decision(6, 1, 0), TestData.fleet(DEPOT, 6, 2, 2)));
        assertTrue(e.getMessage().contains("too large"), e.getMessage());
    }

    @Test
    void moreRobodogsThanTheRoverCarriesIsReducedWithAReason() {
        MissionPlan plan = compiler.compile(TestData.verified(TestData.flood()), decision(2, 1, 4), TestData.fleet(DEPOT, 6, 2, 2));
        assertEquals(2, plan.decision().robodogs());
        assertTrue(hasNote(plan, "Only 2 robodog(s) are ready"), plan.notes().toString());
    }

    @Test
    void dronesBelowHalfBatteryStayDocked() {
        Fleet fleet = TestData.fleet(DEPOT, 3, 0, 1);
        drain(fleet, "DRONE_1", 50.0); // exactly 50% left is still allowed
        drain(fleet, "DRONE_2", 50.1);
        MissionPlan plan = compiler.compile(TestData.verified(TestData.flood()), decision(3, 1, 0), fleet);
        assertEquals(2, plan.maxDrones());
        assertTrue(plan.drones().stream().noneMatch(drone -> drone.id().equals("DRONE_2")));
        assertTrue(hasNote(plan, "1 drone(s) stay docked"), plan.notes().toString());
    }

    @Test
    void aRobodogWithTooLittleBatteryStaysOnTheRover() {
        Fleet fleet = TestData.fleet(DEPOT, 4, 1, 1);
        MissionPlan charged = compiler.compile(TestData.verified(TestData.flood()), decision(2, 1, 1), fleet);
        assertEquals(1, charged.robodogs().size());
        fleet.units().stream().filter(Robodog.class::isInstance).forEach(dog -> dog.consumeBattery(50.1));
        MissionPlan low = compiler.compile(TestData.verified(TestData.flood()), decision(2, 1, 1), fleet);
        assertEquals(0, low.robodogs().size());
    }

    @Test
    void noReadyDroneMeansNoPlan() {
        Fleet fleet = TestData.fleet(DEPOT, 2, 0, 1);
        fleet.units().stream().filter(Drone.class::isInstance).forEach(drone -> drone.consumeBattery(60));
        assertThrows(PlanningException.class, () -> compiler.compile(TestData.verified(TestData.flood()), decision(1, 1, 0), fleet));
    }

    @ParameterizedTest
    @CsvSource({"84, true", "88, false"})
    void anIncidentOutOfReachIsRefusedBeforeLaunch(double depotKm, boolean reachable) {
        GeoPoint depot = TestData.CANMORE.offsetByKm(-depotKm, 0); // the rover stops 1.5 km short of the centre
        Incident incident = TestData.verified(TestData.flood());
        if (reachable) {
            assertEquals(2, compiler.compile(incident, decision(2, 1, 0), TestData.fleet(depot, 6, 2, 2)).decision().drones());
        } else {
            PlanningException e = assertThrows(PlanningException.class,
                    () -> compiler.compile(incident, decision(2, 1, 0), TestData.fleet(depot, 6, 2, 2)));
            assertTrue(e.getMessage().contains("cannot reach"), e.getMessage());
            assertTrue(e.getMessage().contains("can go about 85 km"), "the battery is the real limit: " + e.getMessage());
        }
    }

    @Test
    void impossibleNumbersCannotEvenBeAskedFor() {
        assertThrows(IllegalArgumentException.class, () -> decision(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> decision(1, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> decision(1, 1, -1));
    }

    private static void drain(Fleet fleet, String id, double percent) {
        fleet.units().stream().filter(unit -> unit.id().equals(id)).findFirst().map(Unit.class::cast).orElseThrow().consumeBattery(percent);
    }
}
