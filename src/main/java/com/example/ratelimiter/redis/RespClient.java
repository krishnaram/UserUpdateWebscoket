package com.example.ratelimiter.redis;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Minimal synchronous Redis client implementing just enough of the RESP2 protocol
 * to run the rate-limiter Lua script, PING, and SCRIPT LOAD.
 *
 * Each RespClient owns one TCP connection. Thread-safety is the caller's responsibility
 * (the pool hands out one client per request).
 */
public class RespClient implements Closeable {

    private final Socket         socket;
    private final OutputStream   out;
    private final BufferedReader in;

    public RespClient(String host, int port, long timeoutMs) throws IOException {
        this.socket = new Socket(host, port);
        this.socket.setSoTimeout((int) timeoutMs);
        this.socket.setTcpNoDelay(true);
        this.out = socket.getOutputStream();
        this.in  = new BufferedReader(
                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
    }

    // ── High-level commands ──────────────────────────────────────────────────

    public String ping() throws IOException {
        send("PING");
        return (String) readReply();
    }

    public String scriptLoad(String script) throws IOException {
        send("SCRIPT", "LOAD", script);
        return (String) readReply();
    }

    /** EVALSHA sha numkeys [key ...] [arg ...] */
    @SuppressWarnings("unchecked")
    public List<Object> evalsha(String sha, List<String> keys, List<String> args) throws IOException {
        String[] cmd = buildEvalCmd("EVALSHA", sha, keys, args);
        send(cmd);
        return (List<Object>) readReply();
    }

    /** EVAL script numkeys [key ...] [arg ...] — fallback when SHA is missing */
    @SuppressWarnings("unchecked")
    public List<Object> eval(String script, List<String> keys, List<String> args) throws IOException {
        String[] cmd = buildEvalCmd("EVAL", script, keys, args);
        send(cmd);
        return (List<Object>) readReply();
    }

    public boolean isConnected() {
        return socket != null && !socket.isClosed() && socket.isConnected();
    }

    @Override
    public void close() {
        try { socket.close(); } catch (IOException ignored) {}
    }

    // ── RESP encoding ────────────────────────────────────────────────────────

    private void send(String... parts) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append('*').append(parts.length).append("\r\n");
        for (String p : parts) {
            byte[] b = p.getBytes(StandardCharsets.UTF_8);
            sb.append('$').append(b.length).append("\r\n").append(p).append("\r\n");
        }
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    // ── RESP decoding ────────────────────────────────────────────────────────

    private Object readReply() throws IOException {
        String line = in.readLine();
        if (line == null) throw new IOException("Connection closed by Redis");
        char type = line.charAt(0);
        String body = line.substring(1);
        return switch (type) {
            case '+' -> body;                                          // Simple String
            case '-' -> throw new IOException("Redis error: " + body); // Error
            case ':' -> Long.parseLong(body);                          // Integer
            case '$' -> readBulk(Integer.parseInt(body));              // Bulk String
            case '*' -> readArray(Integer.parseInt(body));             // Array
            default   -> throw new IOException("Unknown RESP type: " + type);
        };
    }

    private Object readBulk(int len) throws IOException {
        if (len == -1) return null;
        char[] buf = new char[len];
        int read = 0;
        while (read < len) {
            int r = in.read(buf, read, len - read);
            if (r == -1) throw new IOException("Unexpected EOF in bulk read");
            read += r;
        }
        in.readLine(); // consume trailing CRLF
        return new String(buf);
    }

    private List<Object> readArray(int size) throws IOException {
        if (size == -1) return null;
        List<Object> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) list.add(readReply());
        return list;
    }

    private String[] buildEvalCmd(String command, String scriptOrSha,
                                   List<String> keys, List<String> args) {
        List<String> parts = new ArrayList<>();
        parts.add(command);
        parts.add(scriptOrSha);
        parts.add(String.valueOf(keys.size()));
        parts.addAll(keys);
        parts.addAll(args);
        return parts.toArray(new String[0]);
    }
}
