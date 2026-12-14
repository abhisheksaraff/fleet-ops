package com.fleetops;

import com.fleetops.app.AppContext;
import com.fleetops.config.AppConfig;
import com.fleetops.domain.fleet.Fleet;
import com.fleetops.domain.fleet.UnitFactory;
import com.fleetops.domain.geo.GeoArea;
import com.fleetops.domain.geo.GeoPoint;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.domain.incident.Severity;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

/** Objects that many tests need. Nothing here uses the network, the real settings file or the real clock. */
public final class TestData {

    public static final GeoPoint CANMORE = new GeoPoint(51.0884, -115.3479);
    public static final Instant NOW = Instant.parse("2026-01-15T12:00:00Z");
    public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private TestData() {}

    /** A flood at Canmore that has not been stored or verified yet. */
    public static Incident.Builder flood() {
        return incident(CANMORE, 1.5);
    }

    public static Incident.Builder incident(GeoPoint center, double radiusKm) {
        return Incident.builder(IncidentType.FLOOD, "Flood in Canmore", new GeoArea(center, radiusKm))
                .severity(Severity.MODERATE)
                .estimatedPeople(10)
                .reportedAt(NOW);
    }

    public static Incident verified(Incident.Builder builder) {
        Incident incident = builder.build();
        incident.verify();
        return incident;
    }

    /** One rover with drones and robodogs, and some helicopters, all parked at the depot. */
    public static Fleet fleet(GeoPoint depot, int drones, int robodogs, int helicopters) {
        UnitFactory factory = new UnitFactory();
        Fleet fleet = new Fleet("fleet");
        fleet.add(factory.createCarrier(depot, drones, robodogs));
        for (int i = 0; i < helicopters; i++) {
            fleet.add(factory.createHelicopter(depot));
        }
        return fleet;
    }

    /** Settings for the offline AI. No settings file is read. */
    public static AppConfig mockConfig(String dbUrl) {
        Map<String, String> settings = new HashMap<>();
        settings.put(AppConfig.KEY_LLM_PROVIDER, "mock");
        settings.put(AppConfig.KEY_DB_URL, dbUrl);
        return AppConfig.load(null, settings);
    }

    /** The whole application with the offline AI and nothing saved to disk. */
    public static AppContext mockApp() {
        return AppContext.create(mockConfig(AppConfig.MEMORY_DB_URL), CLOCK);
    }
}
