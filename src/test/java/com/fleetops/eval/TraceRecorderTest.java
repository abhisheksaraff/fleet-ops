package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fleetops.TestData;
import com.fleetops.ai.Json;
import com.fleetops.ai.LlmClient;
import com.fleetops.ai.LlmException;
import com.fleetops.ai.LlmRequest;
import com.fleetops.ai.MockLlmClient;
import com.fleetops.app.AppContext;
import com.fleetops.config.AppConfig;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** What is recorded about a conversation, and that recording never gets in its way. */
class TraceRecorderTest {

    private static final String FLOOD = "Flood in Canmore, Alberta (51.0884, -115.3479). 12 people are stranded. Severity: high.";
    /** The only names of span attributes that the receiver keeps; any other would be reported as a loss. */
    private static final Set<String> ACCEPTED = Set.of("gen_ai.operation.name", "gen_ai.provider.name", "gen_ai.request.model", "gen_ai.input.messages",
            "gen_ai.output.messages", "gen_ai.tool.name", "gen_ai.tool.type", "gen_ai.tool.call.arguments", "gen_ai.tool.call.result");

    private final List<SpanData> spans = new ArrayList<>();
    private CompletableResultCode exportResult = CompletableResultCode.ofSuccess();
    private final Function<Object, EvalTrace> toMemory = settings -> new EvalTrace(new SpanExporter() {
        @Override
        public CompletableResultCode export(Collection<SpanData> ended) {
            spans.addAll(ended);
            return exportResult;
        }

        @Override
        public CompletableResultCode flush() {
            return CompletableResultCode.ofSuccess();
        }

        @Override
        public CompletableResultCode shutdown() {
            return CompletableResultCode.ofSuccess();
        }
    });

    private AppContext app;

    @AfterEach
    void close() {
        if (app != null) {
            app.shutdown();
        }
    }

    private RescueSession session(TraceRecorder recorder) {
        app = AppContext.create(TestData.mockConfig(AppConfig.MEMORY_DB_URL), TestData.CLOCK, client -> recorder.recorded(client, () -> true));
        return new RescueSession(app, recorder);
    }

    /** Answers a message and leaves only its spans in the list. */
    private String say(TraceRecorder recorder, RescueSession session, String message) {
        spans.clear();
        recorder.start(null);
        String answer = session.answer(message);
        assertTrue(recorder.finish(true));
        return answer;
    }

    private static String get(SpanData span, String key) {
        return span.getAttributes().get(AttributeKey.stringKey(key));
    }

    private List<SpanData> ofKind(String operation) {
        return spans.stream().filter(s -> operation.equals(get(s, "gen_ai.operation.name"))).toList();
    }

    private List<String> tools() {
        return ofKind("execute_tool").stream().map(s -> get(s, "gen_ai.tool.name")).toList();
    }

    private Map<?, ?> tool(String name, String part) {
        return (Map<?, ?>) Json.parse(get(ofKind("execute_tool").stream().filter(s -> name.equals(get(s, "gen_ai.tool.name"))).findFirst().orElseThrow(),
                "gen_ai.tool.call." + part));
    }

    // ---- what is recorded ----------------------------------------------------------------------

    @Test
    void everyActionIsRecordedWithItsArgumentsAndResult() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);

        say(recorder, session, FLOOD);
        assertEquals(List.of("check_report", "make_plan"), tools());
        assertEquals(FLOOD, tool("check_report", "arguments").get("report"));
        assertEquals("VERIFIED", tool("check_report", "result").get("status"));
        assertEquals(12L, ((Map<?, ?>) tool("check_report", "result").get("incident")).get("people"));
        assertEquals("high", tool("make_plan", "arguments").get("severity"));
        assertEquals(3L, tool("make_plan", "result").get("drones"));

        say(recorder, session, "use 5 drones");
        assertEquals(List.of("change_plan"), tools());
        assertEquals(5L, tool("change_plan", "arguments").get("drones"));
        assertEquals(5L, tool("change_plan", "result").get("drones"));

        say(recorder, session, "launch, but stop after 45 minutes");
        assertEquals(List.of("abort_mission", "launch_mission"), tools());
        assertEquals("stopped, the units are returning to base", tool("abort_mission", "result").get("status"));
        assertEquals(45.0, tool("launch_mission", "arguments").get("stop_after_minutes"));
        assertEquals("ABORTED", tool("launch_mission", "result").get("status"));
        assertEquals(12L, tool("launch_mission", "result").get("people"));

        say(recorder, session, "make a new plan");
        assertTrue(tools().contains("make_plan"));
        say(recorder, session, "cancel");
        assertEquals(List.of("cancel_plan"), tools());
        assertEquals("cancelled", tool("cancel_plan", "result").get("status"));
    }

    @Test
    void whatWasNotDoneIsNotRecorded() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);
        say(recorder, session, FLOOD);
        say(recorder, session, "how many people are in danger?");
        assertEquals(1, spans.size());
        assertEquals("invoke_agent", get(spans.get(0), "gen_ai.operation.name"));
        say(recorder, session, "do not launch");
        assertEquals(List.of(), tools());
    }

    @Test
    void aRefusedActionIsRecordedWithTheReason() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);
        say(recorder, session, FLOOD);
        say(recorder, session, "use 5 helicopters");
        assertTrue(tool("change_plan", "result").get("error").toString().contains("2 helicopter(s) are ready"));
        assertEquals(StatusCode.ERROR, ofKind("execute_tool").get(0).getStatus().getStatusCode());
    }

    @Test
    void aCappedChangeShowsWhatThePlanReallyGot() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);
        say(recorder, session, FLOOD);
        say(recorder, session, "use 8 drones");
        assertEquals(List.of("change_plan"), tools());
        assertEquals(8L, tool("change_plan", "arguments").get("drones"));
        assertEquals(6L, tool("change_plan", "result").get("drones"));
    }

    @Test
    void everyQuestionToTheAiIsRecordedWithItsAnswer() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);
        say(recorder, session, FLOOD);
        List<SpanData> models = ofKind("chat");
        assertEquals(2, models.size());
        for (SpanData model : models) {
            List<?> question = (List<?>) Json.parse(get(model, "gen_ai.input.messages"));
            assertEquals(List.of("system", "user"), question.stream().map(m -> ((Map<?, ?>) m).get("role")).toList());
            Map<?, ?> answer = (Map<?, ?>) ((List<?>) Json.parse(get(model, "gen_ai.output.messages"))).get(0);
            assertEquals("assistant", answer.get("role"));
            assertFalse(answer.get("content").toString().isBlank());
            assertEquals("mock", get(model, "gen_ai.request.model"));
        }
        // The questions belong to the actions that asked them, and the actions to the message.
        Map<String, String> names = spans.stream().collect(Collectors.toMap(SpanData::getSpanId, SpanData::getName));
        assertEquals(Set.of("execute_tool check_report", "execute_tool make_plan"),
                models.stream().map(m -> names.get(m.getParentSpanId())).collect(Collectors.toSet()));
        assertEquals(1, spans.stream().map(SpanData::getTraceId).distinct().count());
    }

    @Test
    void onlyAttributesThatTheReceiverKeepsAreUsed() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        RescueSession session = session(recorder);
        say(recorder, session, FLOOD + " Launch now.");
        assertTrue(spans.size() > 5);
        spans.forEach(span -> span.getAttributes().forEach((key, value) -> assertTrue(ACCEPTED.contains(key.getKey()), key.getKey())));
        assertEquals("fleetops", spans.get(0).getResource().getAttribute(AttributeKey.stringKey("service.name")));
    }

    @Test
    void aFailedQuestionHasNoInventedAnswerAndTheFailureIsPassedOn() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        LlmException failure = new LlmException("HTTP 503", true);
        LlmClient client = recorder.recorded(new MockLlmClient(request -> {
            throw failure;
        }), () -> true);
        recorder.start(null);
        assertEquals(failure, assertThrows(LlmException.class, () -> client.complete(LlmRequest.text("", "hello"))));
        recorder.finish(true);
        SpanData model = ofKind("chat").get(0);
        assertNotNull(get(model, "gen_ai.input.messages"));
        assertNull(get(model, "gen_ai.output.messages"));
        assertEquals(StatusCode.ERROR, model.getStatus().getStatusCode());
    }

    @Test
    void aQuestionThatIsNotAskedForLackOfTimeIsNotRecorded() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        LlmClient client = recorder.recorded(new MockLlmClient(request -> "hi"), () -> false);
        recorder.start(null);
        client.complete(LlmRequest.text("", "hello"));
        recorder.finish(true);
        assertEquals(List.of(), ofKind("chat"));
    }

    @Test
    void providerAndModelAreSeparated() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        LlmClient client = recorder.recorded(new LlmClient() {
            @Override
            public String name() {
                return "gemini:gemini-2.5-flash";
            }

            @Override
            public String complete(LlmRequest request) {
                return "hi";
            }
        }, () -> true);
        recorder.start(null);
        client.complete(LlmRequest.text("", "hello"));
        recorder.finish(true);
        assertEquals("gemini", get(ofKind("chat").get(0), "gen_ai.provider.name"));
        assertEquals("gemini-2.5-flash", get(ofKind("chat").get(0), "gen_ai.request.model"));
    }

    // ---- secrets -------------------------------------------------------------------------------

    @Test
    void secretsAreRemovedEverywhere() {
        String key = "test-key-\"quoted\"-123"; // also in a form that JSON writes differently
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of(key, " "));
        LlmClient client = recorder.recorded(new MockLlmClient(request -> "you said " + request.user()), () -> true);
        recorder.start(null);
        assertEquals("you said " + key, client.complete(LlmRequest.text("system " + key, key)));
        assertEquals(key, recorder.record("check_report", Map.of("report", key, "list", List.of(key)), () -> key, r -> Map.of("again", Map.of("deep", r))));
        recorder.finish(true);
        assertEquals(3, spans.size());
        String all = spans.toString();
        assertFalse(all.contains("quoted"), all);
        assertTrue(all.contains("[removed]"), all);
    }

    // ---- trouble -------------------------------------------------------------------------------

    @Test
    void aTraceThatIsNotConfirmedIsNotReportedAsSent() {
        exportResult = CompletableResultCode.ofFailure();
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        recorder.start(null);
        assertFalse(recorder.finish(true));
        assertEquals(1, spans.size());
    }

    @Test
    void theAnswersAreTheSameWhateverHappensToTheTrace() {
        List<String> messages = List.of(FLOOD, "use 5 drones", "Update: 14 people, not 12", "approve");
        List<String> expected;
        try (AppContext plain = TestData.mockApp()) {
            RescueSession session = new RescueSession(plain);
            expected = messages.stream().map(session::answer).toList();
        }
        Function<Object, EvalTrace> broken = settings -> {
            throw new IllegalArgumentException("no settings");
        };
        Function<Object, EvalTrace> brokenLater = settings -> new EvalTrace(null);
        for (Function<Object, EvalTrace> traces : List.of(toMemory, broken, brokenLater)) {
            TraceRecorder recorder = new TraceRecorder(traces, List.of());
            RescueSession session = session(recorder);
            List<String> answers = new ArrayList<>();
            for (String message : messages) {
                recorder.start(null);
                answers.add(session.answer(message));
                assertEquals(traces == toMemory, recorder.finish(true));
            }
            assertEquals(expected, answers);
            app.shutdown();
        }
    }

    @Test
    void aResultThatCannotBeDescribedOnlySpoilsTheTrace() {
        TraceRecorder recorder = new TraceRecorder(toMemory, List.of());
        recorder.start(null);
        assertEquals("done", recorder.record("check_report", Map.of(), () -> "done", r -> {
            throw new IllegalStateException("cannot describe");
        }));
        assertFalse(recorder.finish(true), "an incomplete trace must not count as delivered");
        recorder.start(null);
        assertTrue(recorder.finish(true), "the next message starts afresh");
    }
}
