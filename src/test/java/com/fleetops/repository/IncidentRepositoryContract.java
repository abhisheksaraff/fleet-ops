package com.fleetops.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import org.junit.jupiter.api.Test;

/** What every incident store must do. The memory and database versions both run these tests. */
abstract class IncidentRepositoryContract {

    /** A new, empty store. */
    protected abstract IncidentRepository repository();

    private static Incident from(String url) {
        return TestData.flood().sourceUrl(url).build();
    }

    @Test
    void aSavedIncidentGetsAnIdAndCanBeFound() {
        IncidentRepository repository = repository();
        Incident saved = repository.save(from("https://news.example/1"));
        long id = saved.id().orElseThrow();
        assertSame(saved, repository.findById(id).orElseThrow());
        assertSame(saved, repository.findBySourceUrl("https://news.example/1").orElseThrow());
    }

    @Test
    void incidentsAreListedOldestFirst() {
        IncidentRepository repository = repository();
        Incident first = repository.save(from("https://news.example/1"));
        Incident second = repository.save(from("https://news.example/2"));
        assertEquals(java.util.List.of(first, second), repository.findAll());
        assertTrue(second.id().orElseThrow() > first.id().orElseThrow());
    }

    @Test
    void theSameArticleIsRefusedHoweverTheLinkIsWritten() {
        IncidentRepository repository = repository();
        repository.save(from("https://news.example/story"));
        assertThrows(DuplicateIncidentException.class,
                () -> repository.save(from("https://NEWS.example/story/?utm_source=x#top")));
        assertEquals(1, repository.findAll().size());
    }

    @Test
    void incidentsWithoutALinkAreNeverDuplicates() {
        IncidentRepository repository = repository();
        repository.save(from(null));
        repository.save(from("  "));
        assertEquals(2, repository.findAll().size());
    }

    @Test
    void anIncidentCannotBeSavedTwice() {
        IncidentRepository repository = repository();
        Incident incident = repository.save(from("https://news.example/1"));
        assertThrows(IllegalArgumentException.class, () -> repository.save(incident));
    }

    @Test
    void aChangedStateIsStored() {
        IncidentRepository repository = repository();
        Incident incident = repository.save(from("https://news.example/1"));
        incident.verify();
        repository.update(incident);
        assertEquals(1, repository.findByState(IncidentState.VERIFIED).size());
        assertTrue(repository.findByState(IncidentState.NEW).isEmpty());
    }

    @Test
    void updatingSomethingThatWasNeverStoredIsAnError() {
        IncidentRepository repository = repository();
        assertThrows(IllegalArgumentException.class, () -> repository.update(from("https://news.example/1")));
        assertThrows(IllegalArgumentException.class, () -> repository.update(TestData.flood().id(99).build()));
    }

    @Test
    void aDeletedArticleCanBeStoredAgain() {
        IncidentRepository repository = repository();
        long id = repository.save(from("https://news.example/1")).id().orElseThrow();
        assertTrue(repository.deleteById(id));
        assertFalse(repository.deleteById(id));
        assertTrue(repository.findById(id).isEmpty());
        repository.save(from("https://news.example/1"));
        assertEquals(1, repository.findAll().size());
    }

    @Test
    void clearingFinishedIncidentsKeepsActiveOnes() {
        IncidentRepository repository = repository();
        Incident active = repository.save(TestData.verified(TestData.flood()));
        Incident finished = TestData.flood().build();
        finished.reject();
        repository.save(finished);
        assertEquals(java.util.List.of(active), repository.findActive());
        assertEquals(1, repository.deleteFinished());
        assertEquals(java.util.List.of(active), repository.findAll());
        assertEquals(1, repository.deleteAll());
        assertTrue(repository.findAll().isEmpty());
    }

    @Test
    void lookingForNothingFindsNothing() {
        IncidentRepository repository = repository();
        repository.save(from(null));
        assertTrue(repository.findBySourceUrl(null).isEmpty());
        assertTrue(repository.findBySourceUrl(" ").isEmpty());
        assertTrue(repository.findById(12345).isEmpty());
        assertFalse(repository.existsBySourceUrl("https://news.example/none"));
    }

    @Test
    void missingArgumentsAreRefused() {
        IncidentRepository repository = repository();
        assertThrows(NullPointerException.class, () -> repository.save(null));
        assertThrows(NullPointerException.class, () -> repository.update(null));
        assertThrows(NullPointerException.class, () -> repository.findByState(null));
    }
}
