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
    private final ConcurrentHashMap<String, Long> suspendedUntil = new ConcurrentHashMap<>();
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
        suspendedUntil.remove(key);
    }

    /***
     * @param key rate-limit key
     * @return remaining suspension time in milliseconds (0 when not suspended).
     */
    public long suspensionRemainingMs(String key) {
        long now = System.currentTimeMillis();
        Long until = suspendedUntil.get(key);
        if (until == null || until <= now) {
            if (until != null) suspendedUntil.remove(key, until);
            return 0;
        }
        return until - now;
    }

    /***
     * Sliding-window acquire that suspends the key when the budget is exhausted.
     * While suspended every call returns {@code false} until the cooldown elapses.
     *
     * @param key           caller-scoped identity
     * @param maxAttempts   allowed calls per window
     * @param windowMs      sliding-window length
     * @param suspensionMs  cooldown applied when spam is detected
     * @return true when the call is allowed.
     */
    public boolean tryAcquireOrSuspend(String key, int maxAttempts, long windowMs, long suspensionMs) {
        long remaining = suspensionRemainingMs(key);
        if (remaining > 0) return false;
        if (tryAcquire(key, maxAttempts, windowMs)) return true;
        suspendedUntil.put(key, System.currentTimeMillis() + suspensionMs);
        windows.remove(key);
        return false;
    }

    private void sweep(long now) {
        windows.entrySet().removeIf(e -> e.getValue().resetAt < now);
        suspendedUntil.entrySet().removeIf(e -> e.getValue() <= now);
    }
}
