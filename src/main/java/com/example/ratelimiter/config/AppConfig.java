package com.example.ratelimiter.config;

import java.util.Properties;
import java.io.FileInputStream;
import java.io.InputStream;
import java.time.Duration;

/**
 * Reads application.properties from the classpath or an external file.
 * All settings have sensible defaults so the app runs without any config file.
 */
public class AppConfig {

    private final Properties props = new Properties();

    public AppConfig() { load(); }

    private void load() {
        // 1. Load bundled defaults
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            if (in != null) props.load(in);
        } catch (Exception ignored) {}
        // 2. Override from external file if present
        try (InputStream in = new FileInputStream("application.properties")) {
            props.load(in);
        } catch (Exception ignored) {}
        // 3. Override from system properties / env vars
        System.getProperties().forEach((k, v) -> {
            String key = k.toString();
            if (key.startsWith("rl.")) props.setProperty(key, v.toString());
        });
    }

    public int    getInt   (String key, int    def) { return Integer.parseInt(props.getProperty(key, String.valueOf(def))); }
    public long   getLong  (String key, long   def) { return Long.parseLong   (props.getProperty(key, String.valueOf(def))); }
    public boolean getBool (String key, boolean def) { return Boolean.parseBoolean(props.getProperty(key, String.valueOf(def))); }
    public String getString(String key, String  def) { return props.getProperty(key, def); }

    // Convenience accessors ---------------------------------------------------

    public int    httpPort()               { return getInt   ("rl.http.port",                    8080); }
    public boolean enabled()               { return getBool  ("rl.enabled",                       true); }

    // Sliding-window limits
    public int    requestsPerMinute()      { return getInt   ("rl.limits.requests-per-minute",    1000); }
    public int    burstRequests()          { return getInt   ("rl.limits.burst-requests",          200); }
    public long   burstWindowMs()          { return getLong  ("rl.limits.burst-window-ms",        5000); }

    // Redis
    public String redisHost()              { return getString("rl.redis.host",              "localhost"); }
    public int    redisPort()              { return getInt   ("rl.redis.port",                    6379); }
    public long   redisTimeoutMs()         { return getLong  ("rl.redis.timeout-ms",              100);  }
    public int    redisPoolSize()          { return getInt   ("rl.redis.pool-size",                16);  }

    // Circuit breaker
    public int    cbFailureThreshold()     { return getInt   ("rl.cb.failure-threshold-pct",       50);  }
    public int    cbWindowSize()           { return getInt   ("rl.cb.window-size",                  10);  }
    public long   cbWaitOpenMs()           { return getLong  ("rl.cb.wait-open-ms",              5000);  }
    public int    cbHalfOpenCalls()        { return getInt   ("rl.cb.half-open-calls",               5);  }

    // Local fallback cache
    public long   cacheTtlMs()             { return getLong  ("rl.cache.ttl-ms",                 1000);  }
    public int    cacheMaxSize()           { return getInt   ("rl.cache.max-size",              50000);  }
}
