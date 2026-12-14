package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.ai.Json;
import com.fleetops.cli.FleetOpsCli;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The line protocol, first in this process and then with a real one. */
class EvalMainTest {

    private static final String FLOOD = "Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.";

    @TempDir
    Path folder;

    private final ByteArrayOutputStream written = new ByteArrayOutputStream();

    private static String request(String id, String input) {
        return Json.write(Map.of("id", id, "input", input, "otlp", Map.of("OTEL_EXPORTER_OTLP_TRACES_PROTOCOL", "http/protobuf"))) + "\n";
    }

    private List<String> answerAll(String input, UnaryOperator<String> agent) throws IOException {
        EvalMain.answerAll(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new PrintStream(written, false, StandardCharsets.UTF_8), agent);
        return lines();
    }

    private List<String> lines() {
        return written.toString(StandardCharsets.UTF_8).lines().toList();
    }

    @Test
    void everyRequestGetsOneLineWithItsId() throws IOException {
        List<String> lines = answerAll(request("a", "one") + request("7", "two"), message -> "You said\n\"" + message + "\" é 🚁");
        assertEquals(2, lines.size());
        assertEquals(Map.of("id", "a", "output", "You said\n\"one\" é 🚁", "telemetry_export_ok", false), Json.parse(lines.get(0)));
        assertEquals("7", ((Map<?, ?>) Json.parse(lines.get(1))).get("id"));
        assertTrue(written.toString(StandardCharsets.UTF_8).endsWith("}\n"));
    }

    @Test
    void anAnswerIsSentBeforeTheNextRequestIsHandled() throws IOException {
        answerAll(request("1", "one") + request("2", "two"), message -> {
            assertEquals(message.equals("one") ? 0 : 1, lines().size());
            return message;
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "", "[]", "\"text\"", "{\"id\": \"1\"}", "{\"input\": \"hello\"}", "{\"id\": 1, \"input\": \"hello\"}",
            "{\"id\": \"1\", \"input\": null}", "{\"id\": \"1\", \"input\": \"hello\"} more"})
    void anInvalidRequestEndsTheSessionWithoutAnAnswer(String line) {
        assertThrows(RuntimeException.class, () -> answerAll(request("0", "fine") + line + "\n" + request("2", "never reached"), message -> message));
        assertEquals(1, lines().size());
    }

    @Test
    void aBrokenOutputEndsTheSession() {
        PrintStream closed = new PrintStream(written);
        closed.close();
        assertThrows(IOException.class, () -> EvalMain.answerAll(new ByteArrayInputStream(request("1", "hello").getBytes(StandardCharsets.UTF_8)), closed, message -> message));
    }

    @Test
    void otherPrintedTextGoesToTheErrorStream() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        PrintStream answers = new PrintStream(written);
        try {
            System.setOut(answers);
            System.setErr(new PrintStream(errors, true));
            assertSame(answers, EvalMain.reserveOutput());
            System.out.print("a library says hello");
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
        assertEquals("a library says hello", errors.toString());
        assertEquals(0, written.size());
    }

    // ---- a real process ------------------------------------------------------------------------

    private record Result(int exitCode, String out, String err) {}

    /** Starts the program as it is started for an evaluation, in an empty folder so that no settings file is found. */
    private Result start(Map<String, String> settings, String input) throws IOException, InterruptedException {
        Path in = Files.writeString(folder.resolve("in"), input);
        File out = folder.resolve("out").toFile();
        File err = folder.resolve("err").toFile();
        ProcessBuilder program = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), FleetOpsCli.class.getName(), EvalMain.OPTION)
                .directory(folder.toFile()).redirectInput(in.toFile()).redirectOutput(out).redirectError(err);
        program.environment().keySet().removeIf(name -> name.startsWith("LLM_") || name.startsWith("DB_"));
        program.environment().putAll(settings);
        Process process = program.start();
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("The program did not end");
        }
        return new Result(process.exitValue(), Files.readString(out.toPath()), Files.readString(err.toPath()));
    }

    private static String output(String line) {
        return (String) ((Map<?, ?>) Json.parse(line)).get("output");
    }

    @Test
    void aConversationKeepsItsStateAndEndsCleanly() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "mock"), request("1", FLOOD) + request("2", "Use 5 drones") + request("3", "approve"));
        assertEquals(0, result.exitCode(), result.err());
        List<String> lines = result.out().lines().toList();
        assertEquals(3, lines.size(), result.out());
        assertTrue(output(lines.get(0)).contains("Nothing has been launched yet"), lines.get(0));
        assertTrue(output(lines.get(1)).contains("drones from 3 to 5"), lines.get(1));
        assertTrue(output(lines.get(2)).contains("All 12 people in the simulation were rescued"), lines.get(2));
    }

    @Test
    void noInputIsACleanEnd() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "mock"), "");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("", result.out());
    }

    @Test
    void invalidJsonGivesAFailureCodeAndKeepsTheOutputClean() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "mock"), request("1", "hello") + "oops\n");
        assertEquals(1, result.exitCode());
        assertEquals(1, result.out().lines().count(), result.out());
        assertTrue(result.err().contains("The evaluation session failed"), result.err());
    }

    @Test
    void wrongSettingsGiveAFailureCode() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "gemini"), request("1", "hello"));
        assertEquals(1, result.exitCode());
        assertEquals("", result.out());
        assertTrue(result.err().contains("LLM_API_KEY"), result.err());
    }

    @Test
    void savedIncidentsAreNotTouched() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "mock", "DB_URL", "jdbc:h2:./saved"), request("1", FLOOD));
        assertEquals(0, result.exitCode(), result.err());
        try (var files = Files.list(folder)) {
            assertFalse(files.anyMatch(f -> f.getFileName().toString().startsWith("saved")));
        }
    }

    /** An unusable AI (nothing listens at this address) is no crash: the user gets a normal answer. */
    @Test
    void anAiThatCannotBeReachedStillGivesAnAnswer() throws Exception {
        Result result = start(Map.of("LLM_PROVIDER", "ollama", "LLM_MODEL", "none", "LLM_BASE_URL", "http://127.0.0.1:1"), request("1", FLOOD));
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, result.out().lines().count(), result.out());
        assertTrue(output(result.out().strip()).contains("I couldn't check this report"), result.out());
    }
}
