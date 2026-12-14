package com.fleetops.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class SourceUrlsTest {

    @ParameterizedTest
    @ValueSource(strings = {"https://news.example/a", "HTTPS://News.Example/a", "https://news.example/a/", "https://news.example:443/a",
            "https://news.example/a#part", "https://news.example/a?utm_source=x&fbclid=y", "  https://news.example/a  "})
    void everySpellingOfALinkGivesTheSameKey(String url) {
        assertEquals("https://news.example/a", SourceUrls.normalize(url));
    }

    @ParameterizedTest
    @CsvSource({"https://news.example/a, https://news.example/b", "https://news.example/a, https://news.example/A",
            "https://news.example/a?id=1, https://news.example/a?id=2", "https://news.example/a, https://news.example:8443/a"})
    void differentArticlesStayDifferent(String one, String other) {
        assertNotEquals(SourceUrls.normalize(one), SourceUrls.normalize(other));
    }

    @Test
    void textThatIsNotALinkIsStillUsable() {
        assertEquals("not a link", SourceUrls.normalize("Not a Link"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void aMissingLinkIsRefused(String url) {
        assertThrows(IllegalArgumentException.class, () -> SourceUrls.normalize(url));
    }
}
