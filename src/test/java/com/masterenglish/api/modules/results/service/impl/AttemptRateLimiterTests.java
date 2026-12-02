package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.modules.results.service.AttemptRateLimitStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class AttemptRateLimiterTests {

    @Test
    void checkSaveAnswerCapsAtConfiguredLimitAndResetsAfterWindow() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        Clock clock = fixedMutableClock(now);

        AttemptRateLimiter limiter =
                new AttemptRateLimiter(
                        clock, null, 20, 60, 30, 3, Duration.ofSeconds(60), Duration.ofHours(1));
        UUID userId = UUID.randomUUID();

        limiter.checkSaveAnswer(userId);
        limiter.checkSaveAnswer(userId);
        limiter.checkSaveAnswer(userId);

        assertThatThrownBy(() -> limiter.checkSaveAnswer(userId))
                .isInstanceOfSatisfying(
                        RateLimitExceededException.class,
                        ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(60));

        now.set(now.get().plusSeconds(61));
        limiter.checkSaveAnswer(userId);
    }

    @Test
    void checkStartEnforcesHourlyCapAcrossMinuteWindowsWithoutPollutingMinuteQuota() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        Clock clock = fixedMutableClock(now);

        AttemptRateLimiter limiter =
                new AttemptRateLimiter(
                        clock, null, 2, 3, 30, 120, Duration.ofSeconds(60), Duration.ofHours(1));
        UUID userId = UUID.randomUUID();

        limiter.checkStart(userId);
        limiter.checkStart(userId);

        now.set(now.get().plusSeconds(65));
        limiter.checkStart(userId);

        assertThatThrownBy(() -> limiter.checkStart(userId))
                .isInstanceOf(RateLimitExceededException.class);

        now.set(now.get().plus(Duration.ofMinutes(60)));
        limiter.checkStart(userId);
    }

    @Test
    void fallsBackToLocalMemoryWhenDistributedStoreThrows() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        AttemptRateLimitStore failingStore =
                (scope, userId, instant, window, limit) -> {
                    throw new AttemptRateLimitStore.UnavailableException(
                            "Redis down", new RuntimeException("connection refused"));
                };
        AttemptRateLimiter limiter =
                new AttemptRateLimiter(
                        fixedMutableClock(now),
                        failingStore,
                        20,
                        60,
                        30,
                        2,
                        Duration.ofSeconds(60),
                        Duration.ofHours(1));
        UUID userId = UUID.randomUUID();

        limiter.checkSaveAnswer(userId);
        limiter.checkSaveAnswer(userId);
        assertThatThrownBy(() -> limiter.checkSaveAnswer(userId))
                .isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    void doesNotSwallowUnexpectedProgrammingErrorsFromDistributedStore() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        AttemptRateLimitStore buggyStore =
                (scope, userId, instant, window, limit) -> {
                    throw new IllegalArgumentException("bug in caller");
                };
        AttemptRateLimiter limiter =
                new AttemptRateLimiter(
                        fixedMutableClock(now),
                        buggyStore,
                        20,
                        60,
                        30,
                        2,
                        Duration.ofSeconds(60),
                        Duration.ofHours(1));

        assertThatThrownBy(() -> limiter.checkSaveAnswer(UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static Clock fixedMutableClock(AtomicReference<Instant> now) {
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
    }
}
