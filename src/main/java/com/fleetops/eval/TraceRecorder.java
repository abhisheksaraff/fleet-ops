package com.fleetops.eval;

import com.fleetops.ai.Json;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.LlmRequest;
import com.fleetops.mission.MissionException;
import com.fleetops.plan.PlanningException;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Records one message after another: a span for the whole answer, and inside it one for every question to the AI
 * and one for every action of the agent.
 *
 * <p>Recording is an extra. Whatever goes wrong with it is reported on the error stream and makes
 * {@link #finish} return false, but never reaches the agent.
 */
final class TraceRecorder implements ActionLog {

    private final Function<Object, EvalTrace> traces;
    private final List<String> secrets;

    /** The trace of the current message, or null if it is not recorded. */
    private EvalTrace trace;
    private Recording answer;
    private boolean complete;

    /** @param secrets texts that must never be recorded, such as API keys */
    TraceRecorder(Collection<String> secrets) {
        this(EvalTrace::fromSettings, secrets);
    }

    TraceRecorder(Function<Object, EvalTrace> traces, Collection<String> secrets) {
        this.traces = traces;
        this.secrets = secrets.stream().filter(s -> s != null && !s.isBlank()).map(String::strip).distinct().toList();
    }

    // ---- one message ---------------------------------------------------------------------------

    /** Begins the trace of a message. @param otlp the export settings that came with it */
    void start(Object otlp) {
        trace = null;
        answer = null;
        complete = true;
        safely(() -> trace = traces.apply(otlp));
        answer = begin("invoke_agent fleetops", "invoke_agent");
    }

    /** Sends the trace. @return true only if everything was recorded and the receiver confirmed it */
    boolean finish(boolean answered) {
        answer.end(answered);
        boolean[] delivered = {false};
        if (trace != null) {
            EvalTrace ended = trace;
            trace = null;
            safely(() -> delivered[0] = ended.delivered());
            safely(ended::close);
            if (!delivered[0]) {
                System.err.println("The trace of this message was not delivered. The answer is not affected.");
            }
        }
        return delivered[0] && complete;
    }

    // ---- what the agent does -------------------------------------------------------------------

    @Override
    public <T> T record(String action, Map<String, ?> arguments, Supplier<T> work, Function<? super T, Map<String, ?>> result) {
        Recording tool = begin("execute_tool " + action, "execute_tool");
        tool.set("gen_ai.tool.name", () -> action);
        tool.set("gen_ai.tool.type", () -> "function");
        tool.set("gen_ai.tool.call.arguments", () -> Json.write(clean(arguments)));
        boolean done = false;
        try {
            T outcome = work.get();
            tool.set("gen_ai.tool.call.result", () -> Json.write(clean(result.apply(outcome))));
            done = true;
            return outcome;
        } catch (RuntimeException e) {
            boolean refused = e instanceof PlanningException || e instanceof MissionException; // these explain themselves to the user
            tool.set("gen_ai.tool.call.result", () -> Json.write(clean(Map.of("error", refused ? String.valueOf(e.getMessage()) : "The action failed"))));
            throw e;
        } finally {
            tool.end(done);
        }
    }

    /**
     * Wraps the AI so that every question and its answer is recorded. Retries of the same question are one record.
     *
     * @param willAsk false if the client is going to refuse without asking the AI, which is then not recorded
     */
    LlmClient recorded(LlmClient client, BooleanSupplier willAsk) {
        return new LlmClient() {
            @Override
            public String name() {
                return client.name();
            }

            @Override
            public String complete(LlmRequest request) {
                if (!willAsk.getAsBoolean()) {
                    return client.complete(request);
                }
                Recording model = begin("chat", "chat");
                model.set("gen_ai.input.messages", () -> Json.write(clean(request.system().isEmpty()
                        ? List.of(message("user", request.user()))
                        : List.of(message("system", request.system()), message("user", request.user())))));
                boolean done = false;
                try {
                    String text = client.complete(request);
                    model.set("gen_ai.output.messages", () -> Json.write(clean(List.of(message("assistant", text)))));
                    done = true;
                    return text;
                } finally {
                    // Asked last, because with fallback models the name is that of the model that answered.
                    model.set("gen_ai.provider.name", () -> client.name().split(":", 2)[0]);
                    model.set("gen_ai.request.model", () -> client.name().replaceFirst("^[^:]*:", ""));
                    model.end(done);
                }
            }
        };
    }

    private static Map<String, String> message(String role, String content) {
        return Map.of("role", role, "content", content);
    }

    // ---- recording without getting in the way --------------------------------------------------

    private Recording begin(String name, String operation) {
        Recording recording = new Recording();
        if (trace != null) {
            safely(() -> {
                recording.span = trace.tracer().spanBuilder(name).startSpan();
                recording.scope = recording.span.makeCurrent();
            });
            recording.set("gen_ai.operation.name", () -> operation);
        }
        return recording;
    }

    /** A span that has begun, or nothing at all if it could not be started. */
    private final class Recording {

        private Span span;
        private Scope scope;

        void set(String key, Supplier<String> value) {
            if (span != null) {
                safely(() -> span.setAttribute(key, value.get()));
            }
        }

        void end(boolean ok) {
            if (scope != null) {
                safely(scope::close);
            }
            if (span != null) {
                safely(() -> span.setStatus(ok ? StatusCode.OK : StatusCode.ERROR));
                safely(span::end);
            }
        }
    }

    private void safely(Runnable step) {
        try {
            step.run();
        } catch (RuntimeException | LinkageError e) {
            complete = false;
            // Only the kind of error: its text could repeat something that does not belong in a log.
            System.err.println("Tracing problem (" + e.getClass().getSimpleName() + "). The answer is not affected.");
        }
    }

    /** The same JSON value without any secret in its texts. */
    private Object clean(Object value) {
        if (value instanceof String text) {
            for (String secret : secrets) {
                text = text.replace(secret, "[removed]");
            }
            return text;
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(String.valueOf(key), clean(item)));
            return copy;
        }
        if (value instanceof Collection<?> list) {
            List<Object> copy = new ArrayList<>();
            list.forEach(item -> copy.add(clean(item)));
            return copy;
        }
        return value;
    }
}
