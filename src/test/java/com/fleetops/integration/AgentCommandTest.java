package com.fleetops.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.Json;
import com.fleetops.cli.FleetOpsCli;
import com.fleetops.config.AppConfig;
import com.fleetops.app.AppContext;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** The command line, started as a user would start it, with the offline AI. */
class AgentCommandTest {

    private static final String REPORT = "Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded.";

    @TempDir
    Path folder;

    private final StringWriter out = new StringWriter();
    private final StringWriter err = new StringWriter();

    private int run(String typed, String... arguments) {
        return runWithDatabase(AppConfig.MEMORY_DB_URL, typed, arguments);
    }

    private int runWithDatabase(String dbUrl, String typed, String... arguments) {
        CommandLine cli = FleetOpsCli.commandLine(
                () -> AppContext.create(TestData.mockConfig(dbUrl), TestData.CLOCK),
                new ByteArrayInputStream(typed.getBytes(StandardCharsets.UTF_8)));
        cli.setOut(new PrintWriter(out, true));
        cli.setErr(new PrintWriter(err, true));
        return cli.execute(arguments);
    }

    @Test
    void aReportOnStandardInputIsCarriedOutToTheEnd() throws IOException {
        Path results = folder.resolve("results.json");
        assertEquals(0, run(REPORT, "agent", "--input", "-", "--yes", "--output", results.toString()), err.toString());
        assertTrue(out.toString().contains("1 verified, 0 rejected, 1 mission(s) completed"), out.toString());

        Map<?, ?> root = (Map<?, ?>) Json.parse(Files.readString(results));
        Map<?, ?> task = (Map<?, ?>) ((List<?>) root.get("tasks")).get(0);
        assertEquals("VERIFIED", task.get("status"));
        assertEquals("COMPLETED", ((Map<?, ?>) task.get("mission")).get("status"));
    }

    @Test
    void severalReportsAreHandledOneByOne() throws IOException {
        Path tasks = folder.resolve("tasks.txt");
        Files.writeString(tasks, REPORT + "\n---\nFlood drill in Banff (51.1784, -115.5708), 5 people.\n");
        assertEquals(0, run("", "agent", "--input", tasks.toString(), "--yes", "--no-debrief"), err.toString());
        assertTrue(out.toString().contains("2 task(s): 1 verified, 1 rejected, 1 mission(s) completed"), out.toString());
    }

    @Test
    void nothingIsLaunchedWithoutApproval() throws IOException {
        Path tasks = folder.resolve("tasks.txt");
        Files.writeString(tasks, REPORT);
        assertEquals(0, run("n\n", "agent", "--input", tasks.toString()), err.toString());
        assertTrue(out.toString().contains("Plan not approved"), out.toString());
        assertTrue(out.toString().contains("0 mission(s) completed"), out.toString());
    }

    @Test
    void wrongUseIsExplainedAndGivesAnErrorCode() throws IOException {
        Path empty = folder.resolve("empty.txt");
        Files.writeString(empty, "# nothing here\n---\n");
        assertEquals(2, run(REPORT, "agent", "--input", "-"));
        assertEquals(2, run("", "agent", "--input", "-", "--yes"));
        assertEquals(2, run("", "agent", "--input", empty.toString(), "--yes"));
        assertEquals(2, run("", "agent", "--input", folder.resolve("missing.txt").toString(), "--yes"));
        assertEquals(2, run(REPORT, "agent", "--input", "-", "--yes", "--depot-km", "501"));
        assertEquals(2, run("", "agent", "--no-such-option"));
        assertTrue(err.toString().contains("Cannot read the task file"), err.toString());
    }

    @Test
    void aFleetTooFarAwayIsReportedAsAFailure() {
        assertEquals(4, run(REPORT, "agent", "--input", "-", "--yes", "--depot-km", "120"));
        assertTrue(err.toString().contains("cannot reach"), err.toString());
    }

    @Test
    void incidentsAreKeptInTheDatabaseBetweenRuns() {
        String db = "jdbc:h2:" + folder.resolve("fleetops").toAbsolutePath();
        assertEquals(0, runWithDatabase(db, REPORT, "agent", "--input", "-", "--dry-run"), err.toString());
        assertEquals(0, runWithDatabase(db, "", "run", "1", "--yes", "--no-debrief"), err.toString());
        assertTrue(out.toString().contains("Mission launched"), out.toString());
        assertEquals(4, runWithDatabase(db, "", "run", "1", "--yes"), "a completed incident cannot be run again");
        assertEquals(3, runWithDatabase(db, "", "run", "99", "--yes"), "there is no incident 99");
    }
}
