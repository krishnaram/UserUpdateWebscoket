package com.example.ratelimiter;

import com.example.ratelimiter.config.AppConfig;
import com.example.ratelimiter.health.HealthHandler;
import com.example.ratelimiter.http.RateLimiterMiddleware;
import com.example.ratelimiter.http.Router;
import com.example.ratelimiter.ratelimit.RateLimiterService;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

public class Main {

    private static final Logger log = Logger.getLogger(Main.class.getName());

    public static void main(String[] args) throws Exception {
        AppConfig cfg = new AppConfig();

        // ── Services ──────────────────────────────────────────────────────────
        RateLimiterService svc = new RateLimiterService(cfg);
        HealthHandler healthHandler = new HealthHandler(svc);

        // ── Routes ────────────────────────────────────────────────────────────
        Router router = new Router();

        // Demo endpoint — tests that a request passed the rate limiter
        router.add("/hello", ex -> {
            String apiKey = Router.header(ex, "X-API-Key");
            if (apiKey == null) apiKey = Router.queryParam(ex, "api_key");
            Router.send(ex, 200,
                String.format("{\"message\":\"Hello %s, request allowed!\",\"ts\":\"%s\"}",
                    apiKey, Instant.now()));
        });

        router.add("/ping", ex ->
            Router.send(ex, 200, "{\"status\":\"ok\",\"ts\":\"" + Instant.now() + "\"}"));

        // Actuator-style endpoints (not rate-limited)
        router.add("/actuator/health",      healthHandler::handleHealth);
        router.add("/actuator/metrics",     healthHandler::handleMetrics);
        router.add("/actuator/cache-stats", healthHandler::handleCacheStats);

        // Wrap all routes in rate-limiter middleware
        RateLimiterMiddleware middleware = new RateLimiterMiddleware(router, svc);

        // ── HTTP Server ───────────────────────────────────────────────────────
        HttpServer server = HttpServer.create(
            new InetSocketAddress(cfg.httpPort()), 256);
        server.createContext("/", middleware);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor()); // Java 21 virtual threads
        server.start();

        log.info("===================================================");
        log.info("Sliding-Window Rate Limiter started on port " + cfg.httpPort());
        log.info("  GET /hello?api_key=demo");
        log.info("  GET /actuator/health");
        log.info("  GET /actuator/metrics");
        log.info("  GET /actuator/cache-stats");
        log.info("===================================================");

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("Shutting down...");
            server.stop(2);
            svc.shutdown();
        }));
    }
}
