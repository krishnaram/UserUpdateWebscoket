package com.example.ratelimiter.redis;

import com.example.ratelimiter.config.AppConfig;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Simple fixed-size pool of RespClient connections.
 * Clients are borrowed/returned; broken connections are replaced transparently.
 */
public class RedisPool {

    private static final Logger log = Logger.getLogger(RedisPool.class.getName());

    private final String host;
    private final int    port;
    private final long   timeoutMs;
    private final BlockingQueue<RespClient> pool;
    private final AtomicInteger created = new AtomicInteger(0);
    private final int maxSize;

    public RedisPool(AppConfig cfg) {
        this.host      = cfg.redisHost();
        this.port      = cfg.redisPort();
        this.timeoutMs = cfg.redisTimeoutMs();
        this.maxSize   = cfg.redisPoolSize();
        this.pool      = new ArrayBlockingQueue<>(maxSize);
        // Pre-warm with a few connections
        int warmup = Math.min(4, maxSize);
        for (int i = 0; i < warmup; i++) {
            try { pool.offer(newClient()); } catch (IOException e) {
                log.warning("Redis pre-warm failed (will retry on use): " + e.getMessage());
            }
        }
    }

    /** Borrow a client, waiting up to timeoutMs if none available. */
    public RespClient borrow() throws Exception {
        RespClient client = pool.poll(timeoutMs, TimeUnit.MILLISECONDS);
        if (client != null && client.isConnected()) return client;
        // Either none available or a stale connection — create a new one
        return newClient();
    }

    /** Return a client to the pool; discard if broken or pool is full. */
    public void returnClient(RespClient client, boolean broken) {
        if (broken || client == null || !client.isConnected()) {
            if (client != null) client.close();
            created.decrementAndGet();
            return;
        }
        if (!pool.offer(client)) {
            // Pool full — discard
            client.close();
            created.decrementAndGet();
        }
    }

    private RespClient newClient() throws IOException {
        if (created.get() >= maxSize) throw new IOException("Redis pool exhausted");
        created.incrementAndGet();
        return new RespClient(host, port, timeoutMs);
    }

    public void close() {
        pool.forEach(RespClient::close);
        pool.clear();
    }
}
