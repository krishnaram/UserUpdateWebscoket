package com.example.ratelimiter;

import com.example.ratelimiter.config.AppConfig;
import com.example.ratelimiter.ratelimit.LocalCache;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LocalCacheTest {

    @Test
    void putAndGetReturnsValue() {
        LocalCache cache = new LocalCache(new AppConfig());
        cache.put("user1", true);
        assertEquals(Boolean.TRUE, cache.get("user1"));
        cache.shutdown();
    }

    @Test
    void missingKeyReturnsNull() {
        LocalCache cache = new LocalCache(new AppConfig());
        assertNull(cache.get("nonexistent"));
        cache.shutdown();
    }

    @Test
    void statsTrackHitsAndMisses() {
        LocalCache cache = new LocalCache(new AppConfig());
        cache.put("k", false);
        cache.get("k");       // hit
        cache.get("missing"); // miss
        LocalCache.Stats s = cache.stats();
        assertEquals(1, s.hits());
        assertEquals(1, s.misses());
        cache.shutdown();
    }

    @Test
    void expiredEntryReturnsNull() throws InterruptedException {
        // Use minimal TTL via system property override
        System.setProperty("rl.cache.ttl-ms", "50");
        LocalCache cache = new LocalCache(new AppConfig());
        cache.put("key", true);
        Thread.sleep(100);
        assertNull(cache.get("key")); // should have expired
        cache.shutdown();
        System.clearProperty("rl.cache.ttl-ms");
    }
}
