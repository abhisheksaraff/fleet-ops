package com.fleetops.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class TimeLimitedLlmClientTest {

    private static final LlmRequest REQUEST = LlmRequest.text("", "hello");

    private final AtomicLong seconds = new AtomicLong();

    private TimeLimitedLlmClient limited(LlmClient client, Duration requestLimit) {
        return new TimeLimitedLlmClient(client, requestLimit, TimeLimitedLlmClient.LAST_START, () -> seconds.get() * 1_000_000_000L);
    }

    @Test
    void anAnswerInTimeIsPassedOn() {
        LlmClient client = limited(new MockLlmClient(request -> "hi"), Duration.ofSeconds(5));
        assertEquals("hi", client.complete(REQUEST));
        assertEquals(new MockLlmClient(request -> "").name(), client.name());
    }

    @Test
    void failuresArePassedOnUnchanged() {
        LlmException failure = new LlmException("busy", true);
        LlmClient client = limited(new MockLlmClient(request -> {
            throw failure;
        }), Duration.ofSeconds(5));
        assertSame(failure, assertThrows(LlmException.class, () -> client.complete(REQUEST)));
    }

    @Test
    @Timeout(10)
    void aRequestThatHangsIsStopped() throws InterruptedException {
        CountDownLatch stopped = new CountDownLatch(1);
        LlmClient client = limited(new MockLlmClient(request -> {
            try {
                Thread.sleep(60_000);
            } catch (InterruptedException e) {
                stopped.countDown();
            }
            return "too late";
        }), Duration.ofMillis(100));
        LlmException failure = assertThrows(LlmException.class, () -> client.complete(REQUEST));
        assertFalse(failure.isRetryable());
        assertTrue(stopped.await(5, TimeUnit.SECONDS), "the request was not interrupted");
    }

    @Test
    void noRequestStartsLateInAMessageAndTheNextMessageStartsAgain() {
        AtomicInteger calls = new AtomicInteger();
        TimeLimitedLlmClient client = limited(new MockLlmClient(request -> "answer " + calls.incrementAndGet()), Duration.ofSeconds(5));
        seconds.set(1000);
        client.startMessage();
        seconds.set(1039);
        assertEquals("answer 1", client.complete(REQUEST));
        seconds.set(1040);
        assertThrows(LlmException.class, () -> client.complete(REQUEST));
        assertEquals(1, calls.get());
        client.startMessage();
        assertEquals("answer 2", client.complete(REQUEST));
    }

    @Test
    void theLimitsLeaveAWideMarginBelowTwoMinutes() {
        assertTrue(TimeLimitedLlmClient.LAST_START.plus(TimeLimitedLlmClient.REQUEST_LIMIT).toSeconds() <= 60);
    }
}
