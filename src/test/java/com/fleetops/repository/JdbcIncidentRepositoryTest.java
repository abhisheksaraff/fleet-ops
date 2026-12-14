package com.fleetops.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.domain.incident.Incident;
import com.fleetops.domain.incident.IncidentState;
import com.fleetops.repository.jdbc.DriverManagerConnectionSource;
import com.fleetops.repository.jdbc.JdbcIncidentRepository;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The database store, on a real H2 file in a temporary folder. */
class JdbcIncidentRepositoryTest extends IncidentRepositoryContract {

    @TempDir
    Path folder;

    private final List<JdbcIncidentRepository> opened = new ArrayList<>();

    @Override
    protected IncidentRepository repository() {
        return open();
    }

    private DriverManagerConnectionSource source() {
        return new DriverManagerConnectionSource("jdbc:h2:" + folder.resolve("test").toAbsolutePath(), "sa", "");
    }

    private JdbcIncidentRepository open() {
        JdbcIncidentRepository repository = new JdbcIncidentRepository(source());
        opened.add(repository);
        return repository;
    }

    @AfterEach
    void closeAll() {
        opened.forEach(JdbcIncidentRepository::close);
    }

    @Test
    void everythingIsStillThereAfterARestart() {
        JdbcIncidentRepository before = open();
        Incident saved = before.save(TestData.verified(TestData.flood().summary("Creek burst its banks").sourceUrl("https://news.example/1")));
        saved.plan();
        before.update(saved);
        before.close();

        Incident loaded = open().findById(saved.id().orElseThrow()).orElseThrow();
        assertEquals(saved.title(), loaded.title());
        assertEquals(saved.summary(), loaded.summary());
        assertEquals(saved.area(), loaded.area());
        assertEquals(saved.severity(), loaded.severity());
        assertEquals(saved.estimatedPeople(), loaded.estimatedPeople());
        assertEquals(saved.sourceUrl(), loaded.sourceUrl());
        assertEquals(saved.reportedAt(), loaded.reportedAt());
        assertEquals(IncidentState.PLANNED, loaded.state());
    }

    @Test
    void duplicatesAreStillRefusedAfterARestart() {
        JdbcIncidentRepository before = open();
        before.save(TestData.flood().sourceUrl("https://news.example/1").build());
        before.close();
        JdbcIncidentRepository after = open();
        assertThrows(DuplicateIncidentException.class, () -> after.save(TestData.flood().sourceUrl("https://news.example/1").build()));
    }

    @Test
    void veryLongTextIsShortenedButAVeryLongLinkIsRefused() {
        JdbcIncidentRepository repository = open();
        long id = repository.save(TestData.flood().summary("x".repeat(4001)).build()).id().orElseThrow();
        repository.close();
        String stored = open().findById(id).orElseThrow().summary();
        assertEquals(4000, stored.length());
        assertTrue(stored.endsWith("…"));

        Incident longLink = TestData.flood().sourceUrl("https://news.example/" + "x".repeat(2000)).build();
        assertThrows(IllegalArgumentException.class, () -> open().save(longLink));
    }

    @Test
    void aDamagedRowIsReportedClearly() throws SQLException {
        JdbcIncidentRepository repository = open();
        long id = repository.save(TestData.flood().build()).id().orElseThrow();
        repository.close();
        try (Connection connection = source().open(); Statement statement = connection.createStatement()) {
            statement.execute("UPDATE incident SET incident_type = 'VOLCANO'");
        }
        RepositoryException e = assertThrows(RepositoryException.class, () -> open().findById(id));
        assertTrue(e.getMessage().contains("is damaged"), e.getMessage());
    }

    @Test
    void aDatabaseThatCannotBeOpenedIsReportedClearly() {
        RepositoryException e = assertThrows(RepositoryException.class, () -> new JdbcIncidentRepository(() -> {
            throw new SQLException("the disk is full");
        }));
        assertTrue(e.getMessage().contains("the disk is full"), e.getMessage());
    }
}
