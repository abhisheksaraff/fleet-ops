package com.fleetops.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.Survivor;
import com.fleetops.domain.incident.SurvivorStatus;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SurvivorSpawnerTest {

    private static Incident people(int count) {
        return TestData.flood().estimatedPeople(count).build();
    }

    /** The default range is 1 to 20, so only reports of more than 20 people are not simulated one for one. */
    @ParameterizedTest
    @CsvSource({"0, 1", "1, 1", "2, 2", "3, 3", "4, 4", "19, 19", "20, 20", "21, 20", "500, 20"})
    void theNumberOfPeopleIsKeptWithinTheRange(int reported, int simulated) {
        SurvivorSpawner spawner = new SurvivorSpawner(new Random(42));
        assertEquals(simulated, spawner.countFor(people(reported)));
        assertEquals(simulated, spawner.spawn(people(reported)).size());
    }

    @ParameterizedTest
    @CsvSource({"1, 1", "5, 5", "6, 5"})
    void theRangeCanBeChosen(int reported, int simulated) {
        assertEquals(simulated, new SurvivorSpawner(new Random(42), 1, 5).countFor(people(reported)));
    }

    @ParameterizedTest
    @CsvSource({"0, 5", "-1, 5", "6, 5"})
    void anImpossibleRangeIsRefused(int min, int max) {
        assertThrows(IllegalArgumentException.class, () -> new SurvivorSpawner(new Random(42), min, max));
    }

    @Test
    void survivorsStartHiddenInsideTheArea() {
        Incident incident = people(20);
        for (Survivor survivor : new SurvivorSpawner(new Random(42)).spawn(incident)) {
            assertTrue(incident.area().contains(survivor.position()));
            assertEquals(SurvivorStatus.HIDDEN, survivor.status());
        }
    }

    @Test
    void theSameSeedGivesTheSameSurvivors() {
        List<?> first = new SurvivorSpawner(new Random(42)).spawn(people(10)).stream().map(Survivor::position).toList();
        List<?> again = new SurvivorSpawner(new Random(42)).spawn(people(10)).stream().map(Survivor::position).toList();
        assertEquals(first, again);
    }

    @Test
    void idsStayUniqueAcrossIncidents() {
        SurvivorSpawner spawner = new SurvivorSpawner(new Random(42));
        Set<String> ids = new HashSet<>();
        spawner.spawn(people(10)).forEach(survivor -> ids.add(survivor.id()));
        spawner.spawn(people(10)).forEach(survivor -> ids.add(survivor.id()));
        assertEquals(20, ids.size());
    }
}
