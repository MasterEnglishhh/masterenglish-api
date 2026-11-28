package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.common.error.RateLimitExceededException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class AttemptServiceImplTests {

    @Test
    void attemptsC20DoesNotTriggerReplay() {
        var c20ByName =
                new DataIntegrityViolationException(
                        "constraint violation",
                        new ConstraintViolationException(
                                "insert failed",
                                new SQLException("violates check constraint \"attempts_c20\""),
                                "attempts_c20"));
        var c23ByMsg =
                new DataIntegrityViolationException(
                        "ERROR: new row violates check constraint \"attempts_c23\"",
                        new SQLException("violates check constraint \"attempts_c23\""));
        var c2ByName =
                new DataIntegrityViolationException(
                        "unique violation",
                        new ConstraintViolationException(
                                "insert failed",
                                new SQLException(
                                        "duplicate key value violates unique constraint \"attempts_c2\""),
                                "attempts_c2"));
        var c2ByMsgOnly =
                new DataIntegrityViolationException(
                        "duplicate key",
                        new SQLException(
                                "duplicate key value violates unique constraint \"attempts_c2\""));

        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c20ByName)).isFalse();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c23ByMsg)).isFalse();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c2ByName)).isTrue();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c2ByMsgOnly)).isTrue();
    }

    @Test
    void attemptRateLimiterEnforcesStartAndSubmitCapsAndRecoversAfterWindow() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        Clock clock =
                new Clock() {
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

        AttemptRateLimiter limiter = new AttemptRateLimiter(clock, 2, 3, Duration.ofSeconds(60));
        UUID userId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();

        limiter.checkStart(userId);
        now.set(now.get().plusSeconds(10));
        limiter.checkStart(userId);

        assertThatThrownBy(() -> limiter.checkStart(userId))
                .isInstanceOfSatisfying(
                        RateLimitExceededException.class,
                        ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(50));

        // Submit budget is independent and unaffected by start throttling; other users unaffected.
        limiter.checkStart(otherUser);
        limiter.checkSubmit(userId);
        limiter.checkSubmit(userId);
        limiter.checkSubmit(userId);
        assertThatThrownBy(() -> limiter.checkSubmit(userId))
                .isInstanceOf(RateLimitExceededException.class);

        now.set(now.get().plusSeconds(51));
        limiter.checkStart(userId);
    }
}
