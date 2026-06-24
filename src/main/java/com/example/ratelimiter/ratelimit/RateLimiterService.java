package com.example.ratelimiter.ratelimit;

import com.example.ratelimiter.config.AppConfig;
import com.example.ratelimiter.redis.RedisPool;
import com.example.ratelimiter.redis.ScriptManager;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Core rate-limiter service.
 *
 * Decision flow:
 *   1. If rate-limiter disabled  → allow.
 *   2. Ask Redis via CircuitBreaker; cache result locally.
 *   3. Circuit open or Redis error → fall back to LocalCache.
 *   4. Nothing in local cache → fail-open (allow) with a warning.
 */
public class RateLimiterService {

    private static final Logger log = Logger.getLogger(RateLimiterService.class.getName());

    private final AppConfig      cfg;
    private final RedisPool      pool;
    private final ScriptManager  script;
    private final LocalCache     cache;
    private final CircuitBreaker cb;

    public RateLimiterService(AppConfig cfg) {
        this.cfg    = cfg;
        this.pool   = new RedisPool(cfg);
        this.script = new ScriptManager();
        this.cache  = new LocalCache(cfg);
        this.cb     = new CircuitBreaker(cfg);
        script.load(pool);
    }

    public Result isAllowed(String apiKey) {
        if (!cfg.enabled()) return Result.allow("disabled");
        try {
            return cb.execute(() -> {
                try { return checkRedis(apiKey); }
                catch (Exception e) { throw new RuntimeException(e); }
            });
        } catch (Exception e) {
            log.warning("Redis unavailable, using local cache: " + e.getMessage());
            return fallback(apiKey);
        }
    }

    public void shutdown() { pool.close(); cache.shutdown(); }

    public LocalCache     getCache() { return cache; }
    public CircuitBreaker getCb()    { return cb;    }
    public RedisPool      getPool()  { return pool;  }

    // ── private ──────────────────────────────────────────────────────────────

    private Result checkRedis(String apiKey) throws Exception {
        String minuteKey  = "rl:min:"   + apiKey;
        String burstKey   = "rl:burst:" + apiKey;
        long   now        = System.currentTimeMillis();
        String requestId  = UUID.randomUUID().toString();

        List<String> keys = List.of(minuteKey, burstKey);
        List<String> args = List.of(
            String.valueOf(now),
            String.valueOf(cfg.requestsPerMinute()),
            String.valueOf(cfg.burstRequests()),
            "60",
            String.valueOf(cfg.burstWindowMs()),
            requestId
        );

        List<Object> res = script.exec(pool, keys, args);
        boolean allowed  = ((Long) res.get(0)) == 1L;
        String  reason   = (String) res.get(1);

        cache.put(apiKey, allowed);
        if (!allowed) log.fine("Rate-limited [" + apiKey + "]: " + reason);
        return new Result(allowed, reason, false);
    }

    private Result fallback(String apiKey) {
        Boolean cached = cache.get(apiKey);
        if (cached != null) return new Result(cached, "local-cache", true);
        log.warning("No cache entry for [" + apiKey + "], failing open");
        return Result.allow("fail-open");
    }

    public record Result(boolean allowed, String reason, boolean fromFallback) {
        public static Result allow(String r) { return new Result(true, r, false); }
    }
}
