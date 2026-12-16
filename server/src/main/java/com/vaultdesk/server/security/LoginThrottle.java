package com.vaultdesk.server.security;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory brute-force protection.
 * Login: 5 wrong passwords within 15 minutes locks that username for 10 minutes.
 * Reset: at most 3 forgot-password requests per username per 15 minutes.
 * Everything resets when the server restarts.
 */
@Component
public class LoginThrottle {
    private static final int  MAX_FAILS   = 5;
    private static final int  MAX_RESETS  = 3;
    private static final long WINDOW_MS   = 15 * 60_000L;
    private static final long LOCK_MS     = 10 * 60_000L;

    private record State(int fails, long windowStart, long lockedUntil) {}

    private final Map<String, State> logins = new ConcurrentHashMap<>();
    private final Map<String, long[]> resets = new ConcurrentHashMap<>(); // [count, windowStart]

    public static String key(String type, String username) {
        return type + ":" + (username == null ? "" : username.trim().toLowerCase());
    }

    /** Seconds left on a lock, or 0 when not locked. */
    public long lockedSeconds(String key) {
        State s = logins.get(key);
        if (s == null) return 0;
        long left = s.lockedUntil() - System.currentTimeMillis();
        return left > 0 ? (left + 999) / 1000 : 0;
    }

    public void fail(String key) {
        long now = System.currentTimeMillis();
        logins.compute(key, (k, s) -> {
            boolean windowOver = s == null || now - s.windowStart() > WINDOW_MS;
            boolean lockOver = s != null && s.lockedUntil() > 0 && now > s.lockedUntil();
            if (windowOver || lockOver) s = new State(0, now, 0);
            int fails = s.fails() + 1;
            long lock = fails >= MAX_FAILS ? now + LOCK_MS : s.lockedUntil();
            return new State(fails, s.windowStart(), lock);
        });
    }

    public void success(String key) {
        logins.remove(key);
    }

    /** True if this forgot-password request is allowed (and counts it). */
    public boolean allowReset(String key) {
        long now = System.currentTimeMillis();
        boolean[] ok = {true};
        resets.compute(key, (k, v) -> {
            if (v == null || now - v[1] > WINDOW_MS) return new long[]{1, now};
            if (v[0] >= MAX_RESETS) { ok[0] = false; return v; }
            v[0]++;
            return v;
        });
        return ok[0];
    }

    @Scheduled(fixedDelay = 30 * 60 * 1000)
    public void purge() {
        long now = System.currentTimeMillis();
        logins.values().removeIf(s -> now - s.windowStart() > WINDOW_MS && now > s.lockedUntil());
        resets.values().removeIf(v -> now - v[1] > WINDOW_MS);
    }
}