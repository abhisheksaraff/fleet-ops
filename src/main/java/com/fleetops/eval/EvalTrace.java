package com.fleetops.eval;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.resources.Resource;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/** The trace of one message: sends its spans to the address that came with the message, and knows whether they arrived. */
final class EvalTrace implements AutoCloseable {

    private static final String BEARER = "Authorization=Bearer ";
    private static final int WAIT_SECONDS = 4;

    private final CheckedExporter exporter;
    private final SdkTracerProvider provider;

    EvalTrace(SpanExporter target) {
        exporter = new CheckedExporter(target);
        provider = SdkTracerProvider.builder()
                .setResource(Resource.getDefault().merge(Resource.create(Attributes.of(AttributeKey.stringKey("service.name"), "fleetops"))))
                .addSpanProcessor(SimpleSpanProcessor.create(exporter))
                .build();
    }

    /** @throws IllegalArgumentException if the settings are missing or of another kind than expected */
    static EvalTrace fromSettings(Object otlp) {
        String endpoint = setting(otlp, "ENDPOINT");
        String headers = setting(otlp, "HEADERS");
        if (!setting(otlp, "PROTOCOL").equals("http/protobuf") || !headers.startsWith(BEARER)) {
            // The message must not repeat the header, because it holds an access token.
            throw new IllegalArgumentException("expected http/protobuf with a bearer token");
        }
        return new EvalTrace(OtlpHttpSpanExporter.builder()
                .setEndpoint(endpoint)
                .addHeader("Authorization", headers.substring("Authorization=".length()))
                .setTimeout(Duration.ofSeconds(3))
                .build());
    }

    private static String setting(Object otlp, String name) {
        String key = "OTEL_EXPORTER_OTLP_TRACES_" + name;
        if (otlp instanceof Map<?, ?> settings && settings.get(key) instanceof String value) {
            return value;
        }
        throw new IllegalArgumentException("the setting " + key + " is missing");
    }

    Tracer tracer() {
        return provider.get("com.fleetops.eval");
    }

    /**
     * Waits for the spans to be sent. Call it after the last span has ended: by then every export has begun.
     *
     * <p>This does not use {@code forceFlush()}, which can hang although everything arrived: it counts the running
     * exports and then goes through the same live set, so an export that finishes in between is waited for but never
     * seen. The list here only grows, and it is copied first.
     *
     * @return true only if there were spans and the receiver accepted every one
     */
    boolean delivered() {
        List<CompletableResultCode> exports = List.copyOf(exporter.exports);
        return !exports.isEmpty() && CompletableResultCode.ofAll(exports).join(WAIT_SECONDS, TimeUnit.SECONDS).isSuccess();
    }

    @Override
    public void close() {
        exporter.shutdown().join(WAIT_SECONDS, TimeUnit.SECONDS); // not provider.shutdown(), which begins with forceFlush()
    }

    /** Remembers the outcome of every export, which the SDK itself only logs. */
    private static final class CheckedExporter implements SpanExporter {

        private final SpanExporter target;
        private final Collection<CompletableResultCode> exports = new ConcurrentLinkedQueue<>();

        CheckedExporter(SpanExporter target) {
            this.target = target;
        }

        @Override
        public CompletableResultCode export(Collection<SpanData> spans) {
            CompletableResultCode result = target.export(spans);
            exports.add(result);
            return result;
        }

        @Override
        public CompletableResultCode flush() {
            return target.flush();
        }

        @Override
        public CompletableResultCode shutdown() {
            return target.shutdown();
        }
    }
}
