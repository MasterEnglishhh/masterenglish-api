package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.modules.results.service.AttemptRateLimitStore;
import jakarta.annotation.PostConstruct;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import lombok.extern.slf4j.Slf4j;

/**
 * Per-learner sliding-window rate limiter guarding attempt start, answer saves, and submit loops.
 * Uses Redis when {@link AttemptRateLimitStore} is configured and falls back to bounded in-memory
 * tracking otherwise.
 */
@Slf4j
final class AttemptRateLimiter {

    static final int MAX_STARTS_PER_WINDOW = 20;
    static final int MAX_STARTS_PER_HOUR = 60;
    static final int MAX_SUBMITS_PER_WINDOW = 30;
    static final int MAX_SAVE_ANSWERS_PER_WINDOW = 120;
    static final Duration WINDOW = Duration.ofMinutes(1);
    static final Duration HOUR_WINDOW = Duration.ofHours(1);
    private static final int PRUNE_SOFT_THRESHOLD = 1_024;
    private static final int PRUNE_THRESHOLD = 10_000;
    private static final long PRUNE_INTERVAL_MILLIS = 60_000L;

    private final Clock clock;
    private final AttemptRateLimitStore distributedStore;
    private final int maxStartsPerWindow;
    private final int maxStartsPerHour;
    private final int maxSubmitsPerWindow;
    private final int maxSaveAnswersPerWindow;
    private final Duration window;
    private final Duration hourWindow;
    private final Map<UUID, Deque<Instant>> startBuckets = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Instant>> startHourBuckets = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Instant>> submitBuckets = new ConcurrentHashMap<>();
    private final Map<UUID, Deque<Instant>> saveAnswerBuckets = new ConcurrentHashMap<>();
    private final AtomicLong lastPrunedMillis = new AtomicLong(0L);

    AttemptRateLimiter(Clock clock) {
        this(clock, null);
    }

    AttemptRateLimiter(Clock clock, AttemptRateLimitStore distributedStore) {
        this(
                clock,
                distributedStore,
                MAX_STARTS_PER_WINDOW,
                MAX_STARTS_PER_HOUR,
                MAX_SUBMITS_PER_WINDOW,
                MAX_SAVE_ANSWERS_PER_WINDOW,
                WINDOW,
                HOUR_WINDOW);
    }

    AttemptRateLimiter(
            Clock clock, int maxStartsPerWindow, int maxSubmitsPerWindow, Duration window) {
        this(
                clock,
                null,
                maxStartsPerWindow,
                Math.max(maxStartsPerWindow, MAX_STARTS_PER_HOUR),
                maxSubmitsPerWindow,
                MAX_SAVE_ANSWERS_PER_WINDOW,
                window,
                HOUR_WINDOW);
    }

    AttemptRateLimiter(
            Clock clock,
            AttemptRateLimitStore distributedStore,
            int maxStartsPerWindow,
            int maxStartsPerHour,
            int maxSubmitsPerWindow,
            int maxSaveAnswersPerWindow,
            Duration window,
            Duration hourWindow) {
        this.clock = clock;
        this.distributedStore = distributedStore;
        this.maxStartsPerWindow = maxStartsPerWindow;
        this.maxStartsPerHour = maxStartsPerHour;
        this.maxSubmitsPerWindow = maxSubmitsPerWindow;
        this.maxSaveAnswersPerWindow = maxSaveAnswersPerWindow;
        this.window = window;
        this.hourWindow = hourWindow;
    }

    @PostConstruct
    void warnIfInMemory() {
        if (distributedStore == null) {
            log.warn(
                    "AttemptRateLimiter is running in in-memory mode (per-instance). "
                            + "Set AUTH_RATE_LIMIT_BACKEND=redis when running multiple API replicas.");
        }
    }

    void checkStart(UUID userId) {
        Instant now = clock.instant();
        if (distributedStore != null
                && checkDistributed(
                        "start_min",
                        userId,
                        now,
                        window,
                        maxStartsPerWindow,
                        "Too many attempt start requests. Please try again later.")
                && checkDistributed(
                        "start_hour",
                        userId,
                        now,
                        hourWindow,
                        maxStartsPerHour,
                        "Too many attempt start requests. Please try again later.")) {
            return;
        }
        checkPaired(
                startBuckets,
                window,
                maxStartsPerWindow,
                startHourBuckets,
                hourWindow,
                maxStartsPerHour,
                userId,
                now,
                "Too many attempt start requests. Please try again later.");
    }

    void checkSaveAnswer(UUID userId) {
        checkSingle(
                "save_answer",
                saveAnswerBuckets,
                userId,
                maxSaveAnswersPerWindow,
                window,
                "Too many answer save requests. Please try again later.");
    }

    void checkSubmit(UUID userId) {
        checkSingle(
                "submit",
                submitBuckets,
                userId,
                maxSubmitsPerWindow,
                window,
                "Too many attempt submit requests. Please try again later.");
    }

    private void checkSingle(
            String scope,
            Map<UUID, Deque<Instant>> buckets,
            UUID userId,
            int limit,
            Duration targetWindow,
            String message) {
        Instant now = clock.instant();
        if (distributedStore != null
                && checkDistributed(scope, userId, now, targetWindow, limit, message)) {
            return;
        }
        maybePrune(buckets, now, targetWindow);
        Deque<Instant> timestamps = buckets.computeIfAbsent(userId, unused -> new ArrayDeque<>());
        synchronized (timestamps) {
            Instant cutoff = now.minus(targetWindow);
            evictExpired(timestamps, cutoff);
            if (timestamps.size() >= limit) {
                throw new RateLimitExceededException(
                        retryAfterSeconds(now, timestamps.peekFirst(), targetWindow), message);
            }
            timestamps.addLast(now);
        }
    }

    private void checkPaired(
            Map<UUID, Deque<Instant>> primaryBuckets,
            Duration primaryWindow,
            int primaryLimit,
            Map<UUID, Deque<Instant>> secondaryBuckets,
            Duration secondaryWindow,
            int secondaryLimit,
            UUID userId,
            Instant now,
            String message) {
        maybePrune(primaryBuckets, now, primaryWindow);
        maybePrune(secondaryBuckets, now, secondaryWindow);
        Deque<Instant> primary =
                primaryBuckets.computeIfAbsent(userId, unused -> new ArrayDeque<>());
        Deque<Instant> secondary =
                secondaryBuckets.computeIfAbsent(userId, unused -> new ArrayDeque<>());
        synchronized (primary) {
            synchronized (secondary) {
                evictExpired(primary, now.minus(primaryWindow));
                if (primary.size() >= primaryLimit) {
                    throw new RateLimitExceededException(
                            retryAfterSeconds(now, primary.peekFirst(), primaryWindow), message);
                }
                evictExpired(secondary, now.minus(secondaryWindow));
                if (secondary.size() >= secondaryLimit) {
                    throw new RateLimitExceededException(
                            retryAfterSeconds(now, secondary.peekFirst(), secondaryWindow),
                            message);
                }
                primary.addLast(now);
                secondary.addLast(now);
            }
        }
    }

    private boolean checkDistributed(
            String scope,
            UUID userId,
            Instant now,
            Duration targetWindow,
            int limit,
            String message) {
        try {
            long retryAfter =
                    distributedStore.checkAndRecord(scope, userId, now, targetWindow, limit);
            if (retryAfter > 0) {
                throw new RateLimitExceededException(retryAfter, message);
            }
            return true;
        } catch (AttemptRateLimitStore.UnavailableException ex) {
            log.warn(
                    "Distributed attempt rate limit unavailable for scope {} ({}); using local fallback",
                    scope,
                    ex.getCause() != null
                            ? ex.getCause().getClass().getSimpleName()
                            : ex.getClass().getSimpleName());
            return false;
        }
    }

    private void maybePrune(Map<UUID, Deque<Instant>> buckets, Instant now, Duration targetWindow) {
        int size = buckets.size();
        if (size <= PRUNE_SOFT_THRESHOLD) {
            return;
        }
        long nowMillis = now.toEpochMilli();
        long prevMillis = lastPrunedMillis.get();
        if (size > PRUNE_THRESHOLD
                || (nowMillis - prevMillis >= PRUNE_INTERVAL_MILLIS
                        && lastPrunedMillis.compareAndSet(prevMillis, nowMillis))) {
            if (size > PRUNE_THRESHOLD) {
                lastPrunedMillis.set(nowMillis);
            }
            pruneExpired(buckets, now.minus(targetWindow));
        }
    }

    private static void evictExpired(Deque<Instant> timestamps, Instant cutoff) {
        while (!timestamps.isEmpty() && !timestamps.peekFirst().isAfter(cutoff)) {
            timestamps.pollFirst();
        }
    }

    private static long retryAfterSeconds(Instant now, Instant oldest, Duration targetWindow) {
        return oldest == null
                ? targetWindow.toSeconds()
                : Math.max(
                        1L,
                        (Duration.between(now, oldest.plus(targetWindow)).toMillis() + 999) / 1000);
    }

    private static void pruneExpired(Map<UUID, Deque<Instant>> buckets, Instant cutoff) {
        buckets.entrySet()
                .removeIf(
                        entry -> {
                            Deque<Instant> q = entry.getValue();
                            synchronized (q) {
                                evictExpired(q, cutoff);
                                return q.isEmpty();
                            }
                        });
    }
}
