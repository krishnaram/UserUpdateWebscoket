package com.example.ratelimiter.ratelimit;

import com.example.ratelimiter.config.AppConfig;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Logger;

/**
 * Fixed-size in-memory cache with per-entry TTL expiry.
 * Used as the fallback when Redis is unavailable.
 *
 * Design:
 *   - ConcurrentHashMap of (key → CacheEntry{value, expiresAt})
 *   - Background thread evicts expired entries every 500 ms
 *   - When the map is at capacity, incoming writes are silently dropped
 *     (conservative: we keep existing data rather than evicting hot entries)
 *
 * Statistics: hits, misses, evictions — exposed via /actuator/cache-stats.
 */
public class LocalCache {

    private static final Logger log = Logger.getLogger(LocalCache.class.getName());

    private record CacheEntry(boolean allowed, long expiresAt) {}

    private final ConcurrentHashMap<String, CacheEntry> map;
    private final long ttlMs;
    private final int  maxSize;
    private final ScheduledExecutorService cleaner;

    private final LongAdder hits      = new LongAdder();
    private final LongAdder misses    = new LongAdder();
    private final LongAdder evictions = new LongAdder();
    private final LongAdder drops     = new LongAdder();

    public LocalCache(AppConfig cfg) {
        this.ttlMs   = cfg.cacheTtlMs();
        this.maxSize = cfg.cacheMaxSize();
        this.map     = new ConcurrentHashMap<>(Math.min(maxSize, 4096));

        cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "cache-cleaner");
            t.setDaemon(true);
            return t;
        });
        cleaner.scheduleAtFixedRate(this::evictExpired, 500, 500, TimeUnit.MILLISECONDS);
        log.info(String.format("LocalCache ready: ttl=%dms maxSize=%d", ttlMs, maxSize));
    }

    public void put(String key, boolean allowed) {
        if (map.size() >= maxSize) { drops.increment(); return; }
        map.put(key, new CacheEntry(allowed, System.currentTimeMillis() + ttlMs));
    }

    /** Returns null if the key is absent or expired. */
    public Boolean get(String key) {
        CacheEntry e = map.get(key);
        if (e == null) { misses.increment(); return null; }
        if (System.currentTimeMillis() > e.expiresAt()) {
            map.remove(key);
            misses.increment();
            return null;
        }
        hits.increment();
        return e.allowed();
    }

    public void shutdown() { cleaner.shutdownNow(); }

    public Stats stats() {
        return new Stats(hits.sum(), misses.sum(), evictions.sum(), drops.sum(), map.size());
    }

    public record Stats(long hits, long misses, long evictions, long drops, int size) {
        public String toJson() {
            return String.format(
                "{\"hits\":%d,\"misses\":%d,\"evictions\":%d,\"drops\":%d,\"size\":%d}",
                hits, misses, evictions, drops, size);
        }
    }

    private void evictExpired() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<String, CacheEntry>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, CacheEntry> entry = it.next();
            if (now > entry.getValue().expiresAt()) {
                it.remove();
                evictions.increment();
            }
        }
    }
}
