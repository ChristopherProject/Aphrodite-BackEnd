package it.adrian.code.service;

import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * In-memory sliding-window rate limiter. Keys are caller-defined (e.g.
 * {@code login:alice}, {@code otp-send:+393519508016}). Each call to
 * {@link #tryAcquire} consumes one slot; once the window's budget is exhausted
 * subsequent calls return {@code false} until the window resets.
 *
 * <p>Single-instance only — for a multi-node deployment swap this with a
 * Redis-backed limiter. Sufficient for the single-WAR layout this repo ships.
 */
@Service
public class RateLimiter {

    private static final class Window {
        final AtomicInteger count = new AtomicInteger(0);
        final long resetAt;
        Window(long resetAt) {
            this.resetAt = resetAt;
        }
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    /***
     *
     * @param key caller-scoped identity (must be unique per protected resource)
     * @param maxAttempts how many calls are allowed before rejection
     * @param windowMs sliding-window length in milliseconds
     * @return true when the call is within the budget, false when exhausted.
     */
    public boolean tryAcquire(String key, int maxAttempts, long windowMs) {
        long now = System.currentTimeMillis();
        Window w = windows.compute(key, (k, existing) -> {
            if (existing == null || existing.resetAt < now) {
                return new Window(now + windowMs);
            }
            return existing;
        });
        boolean allowed = w.count.incrementAndGet() <= maxAttempts;
        if (random.nextInt(100) == 0) sweep(now);
        return allowed;
    }

    /***
     *
     * @param key the same key passed to {@link #tryAcquire}; clears its budget,
     *            typically called after a successful auth so a legit user is
     *            not penalised by their own past failed attempts.
     */
    public void reset(String key) {
        windows.remove(key);
    }

    private void sweep(long now) {
        windows.entrySet().removeIf(e -> e.getValue().resetAt < now);
    }
}
