# Sliding-Window Rate Limiter

Zero-dependency Java 21 fat jar. No Spring, no Lombok, no external libs.
Uses the JDK's built-in HTTP server + a hand-rolled RESP client for Redis.

## Requirements
- Java 21+ (JRE is enough to *run*; JDK needed only to rebuild)
- Redis 5+ (optional — app degrades gracefully without it)

## Run
```bash
java -jar rate-limiter.jar
```

## Override config without rebuilding
Place an `application.properties` next to the jar and restart:
```properties
rl.http.port=9090
rl.limits.requests-per-minute=500
rl.redis.host=my-redis-host
```
Or pass individual flags:
```bash
java -Drl.limits.requests-per-minute=500 -jar rate-limiter.jar
```

## Test it
```bash
# Allowed request
curl http://localhost:8080/hello?api_key=demo
curl -H "X-API-Key: demo" http://localhost:8080/hello

# No API key → 401
curl http://localhost:8080/ping

# Health / metrics
curl http://localhost:8080/actuator/health
curl http://localhost:8080/actuator/metrics
curl http://localhost:8080/actuator/cache-stats
```

## Architecture
```
Request
  │
  ▼
RateLimiterMiddleware (servlet filter equivalent)
  │  extracts X-API-Key header or ?api_key= param
  ▼
RateLimiterService
  │
  ├─► CircuitBreaker.execute()
  │       │
  │       ▼
  │   ScriptManager.exec()  ──►  Redis (RESP client)
  │       │                        Lua script:
  │       │                         1. INCR per-minute key
  │       │                         2. ZADD/ZREMRANGEBYSCORE burst window
  │       ▼
  │   cache.put(apiKey, result)
  │
  └─► on error: LocalCache fallback → fail-open
```

## Sliding-window algorithm (Redis Lua script)

Two independent windows must both pass:

| Window | Type | Key | Check |
|--------|------|-----|-------|
| Per-minute | Fixed counter (INCR) | `rl:min:<key>` | count ≤ `requests-per-minute` |
| Burst | Sliding (sorted set) | `rl:burst:<key>` | members in last `burst-window-ms` < `burst-requests` |

Running atomically inside a Lua script means no race conditions across nodes.

## Configuration reference

| Property | Default | Description |
|---|---|---|
| `rl.http.port` | 8080 | HTTP listen port |
| `rl.enabled` | true | Master on/off switch |
| `rl.limits.requests-per-minute` | 1000 | Per-key per-minute ceiling |
| `rl.limits.burst-requests` | 200 | Max requests in burst window |
| `rl.limits.burst-window-ms` | 5000 | Burst window width (ms) |
| `rl.redis.host` | localhost | Redis host |
| `rl.redis.port` | 6379 | Redis port |
| `rl.redis.timeout-ms` | 100 | Per-op timeout |
| `rl.redis.pool-size` | 16 | Connection pool size |
| `rl.cb.failure-threshold-pct` | 50 | % failures to open circuit |
| `rl.cb.window-size` | 10 | CB sliding window size |
| `rl.cb.wait-open-ms` | 5000 | Time to stay OPEN (ms) |
| `rl.cb.half-open-calls` | 5 | Probe calls in HALF_OPEN |
| `rl.cache.ttl-ms` | 1000 | Local fallback cache TTL |
| `rl.cache.max-size` | 50000 | Local cache max entries |

## Response headers on every request
| Header | Value |
|---|---|
| `X-RateLimit-Limit` | Configured per-minute limit |
| `X-RateLimit-Reason` | `allowed` / `minute limit` / `burst limit` / `local-cache` / `fail-open` |
| `X-RateLimit-Fallback` | `true` if decision came from local cache |
| `Retry-After` | `1` (only on 429) |
