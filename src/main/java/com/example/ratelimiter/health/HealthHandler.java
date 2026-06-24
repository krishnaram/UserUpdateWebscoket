package com.example.ratelimiter.health;

import com.example.ratelimiter.ratelimit.CircuitBreaker;
import com.example.ratelimiter.ratelimit.LocalCache;
import com.example.ratelimiter.ratelimit.RateLimiterService;
import com.example.ratelimiter.redis.RedisPool;
import com.example.ratelimiter.redis.RespClient;
import com.example.ratelimiter.http.Router;
import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;

public class HealthHandler {

    private final RateLimiterService svc;

    public HealthHandler(RateLimiterService svc) {
        this.svc = svc;
    }

    public void handleHealth(HttpExchange ex) throws IOException {
        String redis = pingRedis();
        boolean up   = redis.equals("UP");
        String body  = String.format(
            "{\"status\":\"%s\",\"redis\":\"%s\",\"circuitBreaker\":\"%s\"}",
            up ? "UP" : "DEGRADED", redis, svc.getCb().getState());
        Router.send(ex, up ? 200 : 207, body);
    }

    public void handleCacheStats(HttpExchange ex) throws IOException {
        Router.send(ex, 200, svc.getCache().stats().toJson());
    }

    public void handleMetrics(HttpExchange ex) throws IOException {
        LocalCache.Stats s = svc.getCache().stats();
        String body = String.format(
            "{\"cache\":{\"hits\":%d,\"misses\":%d,\"evictions\":%d,\"drops\":%d,\"size\":%d}," +
            "\"circuitBreaker\":\"%s\"}",
            s.hits(), s.misses(), s.evictions(), s.drops(), s.size(), svc.getCb().getState());
        Router.send(ex, 200, body);
    }

    private String pingRedis() {
        RespClient client = null;
        boolean broken = false;
        try {
            client = svc.getPool().borrow();
            String pong = client.ping();
            return "PONG".equals(pong) ? "UP" : "UNEXPECTED:" + pong;
        } catch (Exception e) {
            broken = true;
            return "DOWN:" + e.getMessage();
        } finally {
            svc.getPool().returnClient(client, broken);
        }
    }
}
