package com.example.ratelimiter.ratelimit;

import com.example.ratelimiter.config.AppConfig;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.logging.Logger;

/**
 * Manual circuit breaker — no external library required.
 *
 * States:
 *   CLOSED      → normal operation, track failures in sliding window
 *   OPEN        → reject calls immediately, wait for resetTimeMs
 *   HALF_OPEN   → allow a probe batch; if enough succeed → CLOSED, else → OPEN
 */
public class CircuitBreaker {

    private static final Logger log = Logger.getLogger(CircuitBreaker.class.getName());

    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int  failureThresholdPct;
    private final int  windowSize;
    private final long waitOpenMs;
    private final int  halfOpenProbes;

    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicLong openedAt    = new AtomicLong(0);
    private final AtomicInteger probes   = new AtomicInteger(0);
    private final AtomicInteger probeOk  = new AtomicInteger(0);

    // Sliding window of outcome booleans (true = success)
    private final Deque<Boolean> window  = new ArrayDeque<>();
    private final Object windowLock      = new Object();

    public CircuitBreaker(AppConfig cfg) {
        this.failureThresholdPct = cfg.cbFailureThreshold();
        this.windowSize          = cfg.cbWindowSize();
        this.waitOpenMs          = cfg.cbWaitOpenMs();
        this.halfOpenProbes      = cfg.cbHalfOpenCalls();
    }

    /**
     * Execute the supplier with circuit-breaker protection.
     * Throws RuntimeException if the circuit is OPEN.
     */
    public <T> T execute(Supplier<T> action) {
        State s = state.get();
        if (s == State.OPEN) {
            // Check if the wait has elapsed → transition to HALF_OPEN
            if (System.currentTimeMillis() - openedAt.get() >= waitOpenMs) {
                if (state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
                    probes.set(0); probeOk.set(0);
                    log.info("CircuitBreaker → HALF_OPEN");
                }
            } else {
                throw new RuntimeException("CircuitBreaker OPEN");
            }
        }

        try {
            T result = action.get();
            recordSuccess();
            return result;
        } catch (Exception e) {
            recordFailure();
            throw e;
        }
    }

    public State getState() { return state.get(); }

    private void recordSuccess() {
        State s = state.get();
        if (s == State.HALF_OPEN) {
            int ok = probeOk.incrementAndGet();
            int total = probes.incrementAndGet();
            if (total >= halfOpenProbes) {
                // Enough successful probes → close
                state.set(State.CLOSED);
                log.info("CircuitBreaker → CLOSED (probes passed: " + ok + "/" + total + ")");
            }
            return;
        }
        addToWindow(true);
    }

    private void recordFailure() {
        State s = state.get();
        if (s == State.HALF_OPEN) {
            // Any failure in HALF_OPEN → back to OPEN
            openedAt.set(System.currentTimeMillis());
            state.set(State.OPEN);
            log.warning("CircuitBreaker → OPEN (probe failed)");
            return;
        }
        addToWindow(false);
        if (failureRatePct() >= failureThresholdPct && s == State.CLOSED) {
            if (state.compareAndSet(State.CLOSED, State.OPEN)) {
                openedAt.set(System.currentTimeMillis());
                log.warning("CircuitBreaker → OPEN (failure rate " + failureRatePct() + "%)");
            }
        }
    }

    private void addToWindow(boolean success) {
        synchronized (windowLock) {
            if (window.size() >= windowSize) window.pollFirst();
            window.addLast(success);
        }
    }

    private int failureRatePct() {
        synchronized (windowLock) {
            if (window.size() < windowSize) return 0;
            long failures = window.stream().filter(b -> !b).count();
            return (int) (failures * 100 / window.size());
        }
    }
}
