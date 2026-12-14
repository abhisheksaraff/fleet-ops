package com.fleetops.intel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.incident.IncidentType;
import com.fleetops.news.NewsItem;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class TaskReportsTest {

    @Test
    void oneReportBecomesOneLineOfText() {
        assertEquals(List.of("Flood in Canmore. 30 people are stranded."),
                TaskReports.parse("Flood in   Canmore.\n30 people\tare stranded.\n"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"first\n---\nsecond", "first\r\n---\r\nsecond\r\n", "---\nfirst\n  -----  \n\n---\nsecond\n---"})
    void reportsAreSplitAtLinesOfDashes(String text) {
        assertEquals(List.of("first", "second"), TaskReports.parse(text));
    }

    @Test
    void shortDashesAndDashesInsideALineDoNotSplit() {
        assertEquals(List.of("one -- two --- three -- four"), TaskReports.parse("one\n--\ntwo --- three\n--\nfour"));
    }

    @Test
    void commentLinesAreIgnored() {
        assertEquals(List.of("Flood on road #5"), TaskReports.parse("# a note\n   # another\nFlood on road #5"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   \n\t\n", "# only a comment", "---\n---\n# note\n---"})
    void textWithoutAReportGivesNothing(String text) {
        assertTrue(TaskReports.parse(text).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "A quake hit the town, EARTHQUAKE",
        "Wildfire near the village, FIRE",
        "Families face a food shortage, FAMINE",
        "Water is rising quickly, FLOOD",
        "The firefighter waited, FLOOD",
        "EARTHQUAKE then fire, EARTHQUAKE"
    })
    void theKindOfIncidentIsGuessedFromWholeWords(String text, IncidentType expected) {
        assertEquals(expected, TaskReports.guessTopic(text));
    }

    @Test
    void theTitleIsTheFirstSentenceAndIsKeptShort() {
        assertEquals("Flood in Canmore.", TaskReports.toNewsItem("Flood in Canmore. 30 people are stranded.", TestData.NOW).title());
        assertEquals(90, TaskReports.toNewsItem("x".repeat(90), TestData.NOW).title().length());
        String cut = TaskReports.toNewsItem("x".repeat(91), TestData.NOW).title();
        assertEquals(90, cut.length());
        assertTrue(cut.endsWith("..."));
    }

    @Test
    void theSameTextAlwaysGetsTheSameAddress() {
        NewsItem first = TaskReports.toNewsItem("Flood in Canmore", TestData.NOW);
        assertEquals(first.key(), TaskReports.toNewsItem("Flood in Canmore", TestData.NOW.plusSeconds(60)).key());
        assertNotEquals(first.key(), TaskReports.toNewsItem("Flood in Banff", TestData.NOW).key());
    }

    @Test
    void anEmptyReportCannotBeTurnedIntoANewsItem() {
        assertThrows(IllegalArgumentException.class, () -> TaskReports.toNewsItem("  ", TestData.NOW));
    }
}
