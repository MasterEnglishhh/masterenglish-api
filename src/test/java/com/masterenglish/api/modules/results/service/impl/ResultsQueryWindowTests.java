package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.events.NotificationEvents;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ResultsQueryWindowTests {
    final UUID user = UUID.randomUUID();
    final ResultsQueryWindow resolver =
            new ResultsQueryWindow(
                    mock(NotificationEvents.class),
                    Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC));

    @Test
    void inclusiveLocalDatesRespectDstInsteadOfFixedDaySeconds() {
        var spring =
                resolver.resolve(
                        user,
                        LocalDate.parse("2026-03-08"),
                        LocalDate.parse("2026-03-08"),
                        "America/New_York",
                        false);
        assertThat(Duration.between(spring.startInclusive(), spring.endExclusive()).toHours())
                .isEqualTo(23);
        var fall =
                resolver.resolve(
                        user,
                        LocalDate.parse("2026-11-01"),
                        LocalDate.parse("2026-11-01"),
                        "America/New_York",
                        false);
        assertThat(Duration.between(fall.startInclusive(), fall.endExclusive()).toHours())
                .isEqualTo(25);
    }

    @Test
    void validatesBoundsAndPreservesAllTimeCompatibility() {
        assertThat(resolver.resolve(user, null, null, "UTC", false).startInclusive()).isNull();
        assertThat(resolver.resolve(user, null, null, "UTC", true).from())
                .isEqualTo(LocalDate.parse("2026-10-31"));
        assertThatThrownBy(() -> resolver.resolve(user, LocalDate.now(), null, "UTC", true))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> resolver.resolve(user, null, null, "+07:00", false))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        user,
                                        LocalDate.parse("2025-01-01"),
                                        LocalDate.parse("2026-01-02"),
                                        "UTC",
                                        true))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(
                        () ->
                                resolver.resolve(
                                        user,
                                        LocalDate.parse("2026-11-29"),
                                        LocalDate.parse("2026-11-30"),
                                        "UTC",
                                        true))
                .isInstanceOf(BusinessException.class);
        assertThat(
                        resolver.resolve(
                                        user,
                                        LocalDate.parse("2024-02-29"),
                                        LocalDate.parse("2025-02-28"),
                                        "UTC",
                                        true)
                                .from())
                .isEqualTo(LocalDate.parse("2024-02-29"));
    }
}
