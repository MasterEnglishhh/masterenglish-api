package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.RateLimitExceededException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-learner fixed-window rate limiter guarding heavy attempt creation and submit loops against a
 * single API instance without adding extra database round-trips.
 */
final class AttemptRateLimiter {

    static final int MAX_STARTS_PER_WINDOW = 20;
    static final int MAX_SUBMITS_PER_WINDOW = 30;
    static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int PRUNE_THRESHOLD = 10_000;

    private final Clock clock;
    private final int maxStartsPerWindow;
    private final int maxSubmitsPerWindow;
    private final Duration window;
    private final Map<UUID, Deque<Instant>> startBuckets = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Instant>> submitBuckets = new ConcurrentHashMap<>();

    AttemptRateLimiter(Clock clock) {
        this(clock, MAX_STARTS_PER_WINDOW, MAX_SUBMITS_PER_WINDOW, WINDOW);
    }

    AttemptRateLimiter(
            Clock clock, int maxStartsPerWindow, int maxSubmitsPerWindow, Duration window) {
        this.clock = clock;
        this.maxStartsPerWindow = maxStartsPerWindow;
        this.maxSubmitsPerWindow = maxSubmitsPerWindow;
        this.window = window;
    }

    void checkStart(UUID userId) {
        check(
                startBuckets,
                userId,
                maxStartsPerWindow,
                "Too many attempt start requests. Please try again later.");
    }

    void checkSubmit(UUID userId) {
        check(
                submitBuckets,
                userId,
                maxSubmitsPerWindow,
                "Too many attempt submit requests. Please try again later.");
    }

    private void check(Map<UUID, Deque<Instant>> buckets, UUID userId, int limit, String message) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(window);
        if (buckets.size() > PRUNE_THRESHOLD) {
            pruneExpired(buckets, cutoff);
        }
        Deque<Instant> timestamps = buckets.computeIfAbsent(userId, unused -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= limit) {
                Instant oldest = timestamps.peekFirst();
                long retryAfter =
                        oldest == null
                                ? window.toSeconds()
                                : Math.max(
                                        1L,
                                        (Duration.between(now, oldest.plus(window)).toMillis()
                                                        + 999)
                                                / 1000);
                throw new RateLimitExceededException(retryAfter, message);
            }
            timestamps.addLast(now);
        }
    }

    private static void pruneExpired(Map<UUID, Deque<Instant>> buckets, Instant cutoff) {
        buckets.entrySet()
                .removeIf(
                        entry -> {
                            Deque<Instant> q = entry.getValue();
                            synchronized (q) {
                                while (!q.isEmpty() && !q.peekFirst().isAfter(cutoff)) {
                                    q.pollFirst();
                                }
                                return q.isEmpty();
                            }
                        });
    }
}
