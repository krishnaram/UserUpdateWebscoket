package com.example.ratelimiter.redis;

import java.util.List;
import java.util.logging.Logger;

/**
 * Loads the Lua script into Redis and caches the SHA.
 * Falls back to inline EVAL if the SHA is missing (e.g. after Redis restart).
 */
public class ScriptManager {

    private static final Logger log = Logger.getLogger(ScriptManager.class.getName());

    private volatile String sha;

    public void load(RedisPool pool) {
        RespClient client = null;
        boolean broken = false;
        try {
            client = pool.borrow();
            sha = client.scriptLoad(LuaScript.SOURCE);
            log.info("Lua script loaded, SHA=" + sha);
        } catch (Exception e) {
            broken = true;
            log.warning("Could not pre-load Lua script (will retry on first use): " + e.getMessage());
        } finally {
            pool.returnClient(client, broken);
        }
    }

    public List<Object> exec(RedisPool pool, List<String> keys, List<String> args) throws Exception {
        RespClient client = null;
        boolean broken = false;
        try {
            client = pool.borrow();
            if (sha != null) {
                try {
                    return client.evalsha(sha, keys, args);
                } catch (Exception e) {
                    if (e.getMessage() != null && e.getMessage().contains("NOSCRIPT")) {
                        log.warning("NOSCRIPT — reloading Lua script");
                        sha = client.scriptLoad(LuaScript.SOURCE);
                        return client.evalsha(sha, keys, args);
                    }
                    throw e;
                }
            } else {
                // SHA never loaded (Redis was down at startup)
                sha = client.scriptLoad(LuaScript.SOURCE);
                return client.evalsha(sha, keys, args);
            }
        } catch (Exception e) {
            broken = true;
            throw e;
        } finally {
            pool.returnClient(client, broken);
        }
    }
}
