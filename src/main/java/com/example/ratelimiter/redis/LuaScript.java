package com.example.ratelimiter.redis;

/**
 * The sliding-window rate-limiter Lua script.
 *
 * Dual-window strategy (both must pass):
 *   1. Per-minute fixed counter  — guards against sustained high throughput.
 *   2. Sliding burst window (sorted set) — guards against short-burst spikes.
 *
 * Running atomically in Redis means no race conditions across distributed nodes.
 *
 * KEYS[1] = per-minute counter key  e.g. "rl:min:apikey123"
 * KEYS[2] = burst sorted-set key    e.g. "rl:burst:apikey123"
 *
 * ARGV[1] = now (epoch ms as string)
 * ARGV[2] = limit_per_minute
 * ARGV[3] = limit_burst  (max requests in burst window)
 * ARGV[4] = 60           (minute TTL in seconds)
 * ARGV[5] = window_ms    (burst window size in ms)
 * ARGV[6] = request_id   (unique member for sorted set)
 *
 * Returns: array [1, "allowed"] or [0, "minute limit"] or [0, "burst limit"]
 */
public final class LuaScript {

    private LuaScript() {}

    public static final String SOURCE =
        "local minute_key  = KEYS[1]\n" +
        "local burst_key   = KEYS[2]\n" +
        "local now         = tonumber(ARGV[1])\n" +
        "local limit_min   = tonumber(ARGV[2])\n" +
        "local limit_burst = tonumber(ARGV[3])\n" +
        "local ttl_min     = tonumber(ARGV[4])\n" +
        "local window_ms   = tonumber(ARGV[5])\n" +
        "local request_id  = ARGV[6]\n" +
        "\n" +
        "-- 1. Per-minute fixed window\n" +
        "local min_count = redis.call(\'INCR\', minute_key)\n" +
        "if min_count == 1 then\n" +
        "  redis.call(\'EXPIRE\', minute_key, ttl_min)\n" +
        "end\n" +
        "if min_count > limit_min then\n" +
        "  return {0, \'minute limit\'}\n" +
        "end\n" +
        "\n" +
        "-- 2. Sliding burst window (sorted set)\n" +
        "local cutoff = now - window_ms\n" +
        "redis.call(\'ZREMRANGEBYSCORE\', burst_key, 0, cutoff)\n" +
        "local burst_count = redis.call(\'ZCARD\', burst_key)\n" +
        "if burst_count >= limit_burst then\n" +
        "  return {0, \'burst limit\'}\n" +
        "end\n" +
        "\n" +
        "redis.call(\'ZADD\', burst_key, now, request_id)\n" +
        "redis.call(\'EXPIRE\', burst_key, math.ceil(window_ms / 1000) + 1)\n" +
        "return {1, \'allowed\'}";
}
