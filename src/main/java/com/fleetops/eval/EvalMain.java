package com.fleetops.eval;

import com.fleetops.ai.Json;
import com.fleetops.ai.JsonException;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.TimeLimitedLlmClient;
import com.fleetops.app.AppContext;
import com.fleetops.config.AppConfig;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Entry point for automatic evaluation ({@code --eval-session}): one {@link RescueSession} for the whole run,
 * one JSON line in per message and one JSON line out per answer, until the input ends.
 *
 * <p>Only those lines reach the standard output. Everything else the program or a library prints goes to the
 * standard error stream.
 */
public final class EvalMain {

    public static final String OPTION = "--eval-session";

    static final int OK = 0;
    static final int FAILED = 1;

    private EvalMain() {}

    /** Runs a session on the standard streams. @return the exit code: 0 if every message was answered */
    public static int run() {
        return run(System.in, reserveOutput(), Path.of(".env"), System.getenv());
    }

    /** Keeps the standard output for the answers; whatever else is printed there goes to the error stream from now on. */
    static PrintStream reserveOutput() {
        PrintStream answers = System.out;
        System.setOut(System.err);
        return answers;
    }

    static int run(InputStream in, PrintStream answers, Path envFile, Map<String, String> environment) {
        // Every run starts empty and leaves the user's saved incidents alone, whatever DB_URL says.
        Map<String, String> settings = new HashMap<>(environment);
        settings.put(AppConfig.KEY_DB_URL, AppConfig.MEMORY_DB_URL);
        TimeLimitedLlmClient[] ai = new TimeLimitedLlmClient[1];
        try {
            AppConfig config = AppConfig.load(envFile, settings);
            TraceRecorder recorder = new TraceRecorder(secrets(config, environment));
            UnaryOperator<LlmClient> limited = client -> {
                ai[0] = new TimeLimitedLlmClient(client);
                return recorder.recorded(ai[0], ai[0]::hasTime);
            };
            try (AppContext app = AppContext.create(config, Clock.systemUTC(), limited)) {
                RescueSession session = new RescueSession(app, recorder);
                answerAll(in, answers, recorder, message -> {
                    ai[0].startMessage();
                    return session.answer(message);
                });
            }
            return OK;
        } catch (Throwable e) {
            System.err.println("The evaluation session failed: " + e);
            for (StackTraceElement line : e.getStackTrace()) {
                System.err.println("\tat " + line);
            }
            return FAILED;
        }
    }

    /** The values that must never appear in a trace. */
    private static List<String> secrets(AppConfig config, Map<String, String> environment) {
        List<String> secrets = new ArrayList<>();
        config.llmApiKey().ifPresent(secrets::add);
        environment.forEach((name, value) -> {
            if (name.endsWith("API_KEY")) {
                secrets.add(value);
            }
        });
        return secrets;
    }

    /**
     * Answers each line until the input ends.
     *
     * @throws JsonException if a line is not a valid request
     * @throws IOException if a line cannot be read or an answer cannot be written
     */
    static void answerAll(InputStream in, PrintStream answers, TraceRecorder recorder, UnaryOperator<String> agent) throws IOException {
        BufferedReader lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String line;
        while ((line = lines.readLine()) != null) {
            if (!(Json.parse(line) instanceof Map<?, ?> request)) {
                throw new JsonException("A request must be a JSON object");
            }
            String id = text(request, "id");
            String message = text(request, "input");

            String answer = null;
            boolean delivered;
            recorder.start(request.get("otlp"));
            try {
                answer = agent.apply(message);
            } finally {
                delivered = recorder.finish(answer != null);
            }
            Map<String, Object> reply = new LinkedHashMap<>();
            reply.put("id", id);
            reply.put("output", answer);
            reply.put("telemetry_export_ok", delivered);
            answers.write((Json.write(reply) + "\n").getBytes(StandardCharsets.UTF_8));
            answers.flush();
            if (answers.checkError()) {
                throw new IOException("The answer could not be written");
            }
        }
    }

    private static String text(Map<?, ?> request, String field) {
        if (request.get(field) instanceof String value) {
            return value;
        }
        throw new JsonException("A request needs the text field \"" + field + "\"");
    }
}
