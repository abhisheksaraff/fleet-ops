package com.fleetops.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.geo.GeoArea;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AreaGridTest {

    private static final GeoArea AREA = new GeoArea(TestData.CANMORE, 1.5);

    @ParameterizedTest
    @CsvSource({"1, 1", "2, 2", "3, 3", "4, 2", "5, 3", "9, 3", "20, 3"})
    void theSquareIsCutToSuitTheNumberOfDrones(int drones, int perSide) {
        assertEquals(perSide, AreaGrid.cellsPerSide(drones));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void thePartsCoverTheWholeSquareAndStayInside(int perSide) {
        List<GeoArea> cells = AreaGrid.split(AREA, perSide);
        assertEquals(perSide * perSide, cells.size());
        assertEquals(AREA.areaKm2(), cells.stream().mapToDouble(GeoArea::areaKm2).sum(), 1e-9);
        assertTrue(cells.stream().allMatch(cell -> AREA.contains(cell.center())));
    }

    @ParameterizedTest
    @CsvSource({"1, 1, 9", "2, 2, 5", "4, 4, 3", "9, 9, 1", "12, 9, 1"})
    void partsAreSharedOutEvenlyAndNoneIsLost(int drones, int groups, int largest) {
        List<GeoArea> cells = AreaGrid.split(AREA, 3);
        List<List<GeoArea>> shares = AreaGrid.assign(cells, drones);
        assertEquals(groups, shares.size());
        assertEquals(largest, shares.stream().mapToInt(List::size).max().orElseThrow());
        assertEquals(cells, shares.stream().flatMap(List::stream).toList());
    }

    @Test
    void impossibleNumbersAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> AreaGrid.cellsPerSide(0));
        assertThrows(IllegalArgumentException.class, () -> AreaGrid.split(AREA, 0));
        assertThrows(IllegalArgumentException.class, () -> AreaGrid.split(AREA, 4));
        assertThrows(IllegalArgumentException.class, () -> AreaGrid.assign(List.of(AREA), 0));
    }
}
