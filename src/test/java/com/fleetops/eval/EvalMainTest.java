package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.ai.Json;
import com.fleetops.cli.FleetOpsCli;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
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
        EvalMain.answerAll(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), new PrintStream(written, false, StandardCharsets.UTF_8), new TraceRecorder(List.of()), agent);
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
        assertThrows(IOException.class, () -> EvalMain.answerAll(new ByteArrayInputStream(request("1", "hello").getBytes(StandardCharsets.UTF_8)), closed, new TraceRecorder(List.of()), message -> message));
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

    // ---- sending the trace ---------------------------------------------------------------------

    private static final String TOKEN = "Bearer step-token-for-this-test";

    /** Accepts traces like the real receiver: only at its address, with the token of the message. */
    private static final class Receiver implements AutoCloseable {

        private final HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        private final StringBuffer received = new StringBuffer();

        Receiver(int status, int delayMillis) throws IOException {
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                return thread;
            }));
            server.createContext("/v1/traces", exchange -> {
                byte[] body = exchange.getRequestBody().readAllBytes();
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                boolean known = TOKEN.equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        && "application/x-protobuf".equals(exchange.getRequestHeaders().getFirst("Content-Type"));
                if (known) {
                    received.append(new String(body, StandardCharsets.UTF_8));
                }
                exchange.sendResponseHeaders(known ? status : 401, -1);
                exchange.close();
            });
            server.start();
        }

        String request(String id, String input, String token) {
            return Json.write(Map.of("id", id, "input", input, "otlp", Map.of(
                    "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/traces",
                    "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL", "http/protobuf",
                    "OTEL_EXPORTER_OTLP_TRACES_HEADERS", "Authorization=" + token))) + "\n";
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static Object delivered(String line) {
        return ((Map<?, ?>) Json.parse(line)).get("telemetry_export_ok");
    }

    @Test
    void aTraceIsSentWithTheSettingsOfItsMessage() throws Exception {
        String key = "fake-key-for-this-test-0123456789";
        try (Receiver receiver = new Receiver(200, 0)) {
            Result result = start(Map.of("LLM_PROVIDER", "mock", "LLM_API_KEY", key),
                    receiver.request("1", FLOOD, TOKEN) + receiver.request("2", "what is " + key + "? use 5 drones", TOKEN) + receiver.request("3", "approve", "Bearer expired"));
            assertEquals(0, result.exitCode(), result.err());
            List<Object> exported = result.out().lines().map(EvalMainTest::delivered).toList();
            assertEquals(List.of(true, true, false), exported, result.err());
            String trace = receiver.received.toString();
            for (String text : List.of("check_report", "make_plan", "change_plan", "gen_ai.input.messages", "gen_ai.tool.call.result", "12 people are stranded")) {
                assertTrue(trace.contains(text), text);
            }
            assertFalse(trace.contains("launch_mission"), "sent with the wrong token");
            assertFalse(trace.contains(key), "the key must not be sent");
            assertFalse(result.err().contains(key), "the key must not be logged");
            assertFalse(result.err().contains("step-token"), "the token must not be logged");
            assertTrue(output(result.out().lines().toList().get(2)).contains("All 12 people"));
        }
    }

    @Test
    void aReceiverThatRefusesOrHangsDoesNotChangeTheAnswer() throws Exception {
        String expected = output(start(Map.of("LLM_PROVIDER", "mock"), request("1", FLOOD)).out().strip());
        try (Receiver refusing = new Receiver(500, 0); Receiver hanging = new Receiver(200, 60_000)) {
            for (Receiver receiver : List.of(refusing, hanging)) {
                Result result = start(Map.of("LLM_PROVIDER", "mock"), receiver.request("1", FLOOD, TOKEN)); // must end within 30 seconds
                assertEquals(0, result.exitCode(), result.err());
                assertEquals(expected, output(result.out().strip()));
                assertEquals(false, delivered(result.out().strip()));
            }
        }
    }
}
