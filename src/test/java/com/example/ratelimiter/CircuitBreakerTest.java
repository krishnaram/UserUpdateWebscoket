package com.example.ratelimiter;

import com.example.ratelimiter.config.AppConfig;
import com.example.ratelimiter.ratelimit.CircuitBreaker;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CircuitBreakerTest {

    @Test
    void startsInClosedState() {
        CircuitBreaker cb = new CircuitBreaker(new AppConfig());
        assertEquals(CircuitBreaker.State.CLOSED, cb.getState());
    }

    @Test
    void allowsCallsWhenClosed() {
        CircuitBreaker cb = new CircuitBreaker(new AppConfig());
        String result = cb.execute(() -> "ok");
        assertEquals("ok", result);
    }

    @Test
    void opensAfterFailureThreshold() {
        System.setProperty("rl.cb.window-size",          "4");
        System.setProperty("rl.cb.failure-threshold-pct","50");
        System.setProperty("rl.cb.wait-open-ms",         "60000");
        CircuitBreaker cb = new CircuitBreaker(new AppConfig());

        // Trigger 3 failures out of 4 calls → 75% failure rate → OPEN
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            try {
                cb.execute(() -> {
                    if (idx < 3) throw new RuntimeException("fail");
                    return "ok";
                });
            } catch (Exception ignored) {}
        }
        assertEquals(CircuitBreaker.State.OPEN, cb.getState());

        System.clearProperty("rl.cb.window-size");
        System.clearProperty("rl.cb.failure-threshold-pct");
        System.clearProperty("rl.cb.wait-open-ms");
    }

    @Test
    void openCircuitRejectsCallsImmediately() {
        System.setProperty("rl.cb.window-size",          "2");
        System.setProperty("rl.cb.failure-threshold-pct","50");
        System.setProperty("rl.cb.wait-open-ms",         "60000");
        CircuitBreaker cb = new CircuitBreaker(new AppConfig());

        // Force open
        for (int i = 0; i < 2; i++) {
            try { cb.execute(() -> { throw new RuntimeException("fail"); }); }
            catch (Exception ignored) {}
        }
        assertEquals(CircuitBreaker.State.OPEN, cb.getState());
        assertThrows(RuntimeException.class, () -> cb.execute(() -> "should not run"));

        System.clearProperty("rl.cb.window-size");
        System.clearProperty("rl.cb.failure-threshold-pct");
        System.clearProperty("rl.cb.wait-open-ms");
    }
}
