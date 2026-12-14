package com.fleetops.safety;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.command.CommandStatus;
import com.fleetops.command.FlyToCommand;
import com.fleetops.command.ReturnToBaseCommand;
import com.fleetops.domain.fleet.Carrier;
import com.fleetops.domain.fleet.Drone;
import com.fleetops.domain.fleet.Fleet;
import com.fleetops.domain.fleet.Helicopter;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.sim.SimulationEngine;
import com.fleetops.sim.World;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Covers UnitReadyRule, BatteryReserveRule, ServiceAreaRule, SafetyPolicy and VerifiedCommand. */
class SafetyRulesTest {

    private static final GeoPoint BASE = TestData.CANMORE;

    private final Drone drone = new Drone("DRONE_1", BASE);

    private static GeoPoint north(double km) {
        return BASE.offsetByKm(km, 0);
    }

    // ---- unit ready ----------------------------------------------------------------------------

    @Test
    void anIdleChargedUnitIsReady() {
        assertTrue(new UnitReadyRule().check(new FlyToCommand(drone, north(1)), BASE).isEmpty());
    }

    @Test
    void aUnitWithAnEmptyBatteryIsNotReady() {
        drone.consumeBattery(100);
        assertTrue(new UnitReadyRule().check(new FlyToCommand(drone, north(1)), BASE).orElseThrow().contains("no battery left"));
    }

    @Test
    void aUnitOnHoldMayOnlyReturnToBase() {
        drone.dispatch();
        drone.hold();
        UnitReadyRule rule = new UnitReadyRule();
        assertTrue(rule.check(new FlyToCommand(drone, north(1)), BASE).orElseThrow().contains("can only return to base"));
        assertTrue(rule.check(new ReturnToBaseCommand(drone, BASE), BASE).isEmpty());
    }

    @Test
    void aUnitHeadingHomeCannotBeGivenNewWork() {
        drone.dispatch();
        drone.recall();
        assertTrue(new UnitReadyRule().check(new FlyToCommand(drone, north(1)), BASE).isPresent());
    }

    // ---- battery reserve -----------------------------------------------------------------------

    /** A drone uses 1.5% per km, so out, back and a 15% reserve allow just over 28.3 km. */
    @ParameterizedTest
    @CsvSource({"1, true", "28.3, true", "28.4, false", "60, false"})
    void aDroneMustKeepEnoughBatteryToGetHome(double km, boolean allowed) {
        BatteryReserveRule rule = new BatteryReserveRule(BASE, SafetyPolicy.DEFAULT_RESERVE_PERCENT);
        assertEquals(allowed, rule.check(new FlyToCommand(drone, north(km)), BASE).isEmpty());
    }

    @Test
    void aTripThatEndsAtTheBaseNeedsNoReserve() {
        drone.consumeBattery(90); // 10% left, enough for 6.6 km
        BatteryReserveRule rule = new BatteryReserveRule(BASE, SafetyPolicy.DEFAULT_RESERVE_PERCENT);
        assertTrue(rule.check(new ReturnToBaseCommand(drone, BASE), north(6)).isEmpty());
        assertTrue(rule.check(new ReturnToBaseCommand(drone, BASE), north(7)).isPresent());
    }

    @ParameterizedTest
    @ValueSource(doubles = {-0.1, 100, Double.NaN})
    void anImpossibleReserveIsRefused(double reserve) {
        assertThrows(IllegalArgumentException.class, () -> new BatteryReserveRule(BASE, reserve));
    }

    @Test
    void aBatteryRuleNeedsABase() {
        assertThrows(NullPointerException.class, () -> new BatteryReserveRule(null, 15));
    }

    // ---- service area --------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"0, true", "99.9, true", "100.1, false"})
    void aRouteMustStayInsideTheServiceArea(double km, boolean allowed) {
        ServiceAreaRule rule = new ServiceAreaRule(BASE, SafetyPolicy.DEFAULT_SERVICE_RADIUS_KM);
        FlyToCommand flight = new FlyToCommand(new Helicopter("HELI_1", BASE), north(km));
        assertEquals(allowed, rule.check(flight, BASE).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, -1, Double.NaN, Double.POSITIVE_INFINITY})
    void anImpossibleServiceRadiusIsRefused(double km) {
        assertThrows(IllegalArgumentException.class, () -> new ServiceAreaRule(BASE, km));
    }

    // ---- the rules together --------------------------------------------------------------------

    /** The rover's battery (0.5% per km, out and back, plus the reserve) limits it before the service area does. */
    @ParameterizedTest
    @CsvSource({"84.9, true", "85.1, false"})
    void theRoverCanReachAbout85Km(double km, boolean allowed) {
        FlyToCommand drive = new FlyToCommand(new Carrier("ROVER_1", BASE, 6), north(km));
        assertEquals(allowed, SafetyPolicy.standard(BASE).evaluate(drive, BASE).isSafe());
    }

    @Test
    void theReportListsEveryProblemAtOnce() {
        drone.consumeBattery(100);
        SafetyReport report = SafetyPolicy.standard(BASE).evaluate(new FlyToCommand(drone, north(150)), BASE);
        assertFalse(report.isSafe());
        assertEquals(3, report.violations().size());
        assertTrue(report.summary().contains("UnitReady") && report.summary().contains("BatteryReserve")
                && report.summary().contains("ServiceArea"), report.summary());
    }

    @Test
    void anUnsafeCommandIsStoppedBeforeTheUnitMoves() {
        Fleet fleet = new Fleet("fleet");
        fleet.add(drone);
        VerifiedCommand command = SafetyPolicy.standard(BASE).verify(new FlyToCommand(drone, north(50)));

        assertEquals(CommandStatus.FAILED, command.step(new SimulationEngine(new World(fleet))));
        assertTrue(command.wasRejected());
        assertTrue(command.detail().orElseThrow().startsWith("rejected by safety check"));
        assertEquals(BASE, drone.position());
        assertEquals(100, drone.batteryPercent());
    }

    @Test
    void aCommandCannotBeCheckedTwice() {
        VerifiedCommand once = SafetyPolicy.permissive().verify(new FlyToCommand(drone, north(1)));
        assertThrows(IllegalArgumentException.class, () -> SafetyPolicy.permissive().verify(once));
    }
}
