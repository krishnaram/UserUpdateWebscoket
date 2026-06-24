package com.example.ratelimiter.http;

import com.example.ratelimiter.ratelimit.RateLimiterService;
import com.example.ratelimiter.ratelimit.RateLimiterService.Result;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;

/**
 * Wraps any HttpHandler and applies rate limiting.
 * API key is read from X-API-Key header, then api_key query param.
 * Actuator paths (/actuator/*) bypass rate limiting.
 */
public class RateLimiterMiddleware implements HttpHandler {

    private final HttpHandler         inner;
    private final RateLimiterService  svc;

    public RateLimiterMiddleware(HttpHandler inner, RateLimiterService svc) {
        this.inner = inner;
        this.svc   = svc;
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();

        // Skip rate limiting for actuator/health endpoints
        if (path.startsWith("/actuator")) {
            inner.handle(ex);
            return;
        }

        String apiKey = Router.header(ex, "X-API-Key");
        if (apiKey == null || apiKey.isBlank())
            apiKey = Router.queryParam(ex, "api_key");

        if (apiKey == null || apiKey.isBlank()) {
            Router.send(ex, 401, "{\"error\":\"Missing API key. Use X-API-Key header or api_key param.\"}");
            return;
        }

        Result result = svc.isAllowed(apiKey);

        ex.getResponseHeaders().set("X-RateLimit-Limit",    String.valueOf(1000));
        ex.getResponseHeaders().set("X-RateLimit-Reason",   result.reason());
        ex.getResponseHeaders().set("X-RateLimit-Fallback", String.valueOf(result.fromFallback()));

        if (!result.allowed()) {
            ex.getResponseHeaders().set("Retry-After", "1");
            Router.send(ex, 429,
                "{\"error\":\"Too many requests\",\"reason\":\"" + result.reason() + "\"}");
            return;
        }

        inner.handle(ex);
    }
}
