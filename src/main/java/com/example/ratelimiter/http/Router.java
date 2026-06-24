package com.example.ratelimiter.http;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Tiny path → handler router built on com.sun.net.httpserver. */
public class Router implements HttpHandler {

    public interface Handler {
        void handle(HttpExchange ex) throws IOException;
    }

    private final Map<String, Handler> routes = new HashMap<>();

    public void add(String path, Handler handler) {
        routes.put(path, handler);
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        Handler h = routes.get(path);
        if (h == null) {
            send(ex, 404, "Not found");
        } else {
            try {
                h.handle(ex);
            } catch (Exception e) {
                send(ex, 500, "{\"error\":\"" + e.getMessage() + "\"}");
            }
        }
    }

    public static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    public static String queryParam(HttpExchange ex, String name) {
        String query = ex.getRequestURI().getQuery();
        if (query == null) return null;
        for (String pair : query.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && kv[0].equals(name)) return kv[1];
        }
        return null;
    }

    public static String header(HttpExchange ex, String name) {
        return ex.getRequestHeaders().getFirst(name);
    }
}
