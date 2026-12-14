package com.fleetops.ai;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * Decorator that keeps the AI from using up the time there is to answer one user message. Each request, with
 * all its retries and fallback models, has a limit, and once a message has taken long enough no new request is
 * started. Both end in an {@link LlmException}, so the callers carry on with their fixed rules as for any other
 * failure of the AI.
 */
public final class TimeLimitedLlmClient implements LlmClient {

    /** The longest one request may take. */
    public static final Duration REQUEST_LIMIT = Duration.ofSeconds(20);
    /** How long after the start of a message a new request may still begin. */
    public static final Duration LAST_START = Duration.ofSeconds(40);

    private final LlmClient delegate;
    private final Duration requestLimit;
    private final Duration lastStart;
    private final LongSupplier nanoTime;
    private final ExecutorService workers = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "ai-request");
        thread.setDaemon(true); // a request that hangs must not keep the program alive
        return thread;
    });
    private volatile long messageStart;

    public TimeLimitedLlmClient(LlmClient delegate) {
        this(delegate, REQUEST_LIMIT, LAST_START, System::nanoTime);
    }

    /** @param nanoTime the running time in nanoseconds; tests pass their own clock */
    TimeLimitedLlmClient(LlmClient delegate, Duration requestLimit, Duration lastStart, LongSupplier nanoTime) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.requestLimit = Objects.requireNonNull(requestLimit, "requestLimit");
        this.lastStart = Objects.requireNonNull(lastStart, "lastStart");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.messageStart = nanoTime.getAsLong();
    }

    /** Call this when work on a new message begins. */
    public void startMessage() {
        messageStart = nanoTime.getAsLong();
    }

    /** False once a message has taken so long that {@link #complete} refuses without asking the AI. */
    public boolean hasTime() {
        return nanoTime.getAsLong() - messageStart < lastStart.toNanos();
    }

    @Override
    public String name() {
        return delegate.name();
    }

    @Override
    public String complete(LlmRequest request) {
        Objects.requireNonNull(request, "request");
        if (!hasTime()) {
            throw new LlmException("No time left for another AI request for this message", false);
        }
        Future<String> answer = workers.submit(() -> delegate.complete(request));
        try {
            return answer.get(requestLimit.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            answer.cancel(true);
            throw new LlmException("The AI did not answer within " + requestLimit.toSeconds() + " seconds", false, e);
        } catch (InterruptedException e) {
            answer.cancel(true);
            Thread.currentThread().interrupt();
            throw new LlmException("Interrupted while waiting for the AI", false, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException failure) {
                throw failure;
            }
            if (e.getCause() instanceof Error failure) {
                throw failure;
            }
            throw new IllegalStateException(e.getCause());
        }
    }
}
