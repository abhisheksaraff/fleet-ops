package com.fleetops.eval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A trace is confirmed when every span was accepted, also if the last confirmations arrive while it is waiting for them. */
class EvalTraceTest {

    private static final int MESSAGES = 20_000;
    private static final int SPANS = 5;

    private final ExecutorService receiver = Executors.newFixedThreadPool(2);

    @AfterEach
    void stopReceiver() {
        receiver.shutdownNow();
    }

    @Test
    void confirmationsThatArriveDuringTheWaitAreNeverMissed() {
        int missed = 0;
        for (int message = 0; message < MESSAGES && missed == 0; message++) {
            int delay = message % 40 * 1_000;
            if (!deliver(result -> {
                LockSupport.parkNanos(delay);
                result.succeed();
            })) {
                missed++;
            }
        }
        assertEquals(0, missed, "every span was accepted, so every message must be confirmed");
    }

    @Test
    void oneRefusedSpanMeansNotConfirmed() {
        int[] sent = {0};
        assertFalse(deliver(result -> {
            synchronized (sent) {
                if (++sent[0] == 3) {
                    result.fail();
                } else {
                    result.succeed();
                }
            }
        }));
    }

    @Test
    void aSpanThatIsNeverAnsweredMeansNotConfirmed() {
        int[] sent = {0};
        assertFalse(deliver(result -> {
            synchronized (sent) {
                if (++sent[0] != 3) {
                    result.succeed();
                }
            }
        }));
    }

    /** Sends the spans of one message. The answer to each comes from another thread, like that of a real receiver. */
    private boolean deliver(Consumer<CompletableResultCode> answer) {
        try (EvalTrace trace = new EvalTrace(new SpanExporter() {
            @Override
            public CompletableResultCode export(Collection<SpanData> spans) {
                CompletableResultCode result = new CompletableResultCode();
                receiver.execute(() -> answer.accept(result));
                return result;
            }

            @Override
            public CompletableResultCode flush() {
                return CompletableResultCode.ofSuccess();
            }

            @Override
            public CompletableResultCode shutdown() {
                return CompletableResultCode.ofSuccess();
            }
        })) {
            for (int i = 0; i < SPANS; i++) {
                trace.tracer().spanBuilder("span").startSpan().end();
            }
            return trace.delivered();
        }
    }
}
