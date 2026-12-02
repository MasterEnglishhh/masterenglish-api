package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.NotificationEvents;
import com.masterenglish.api.common.time.TimeZones;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class ResultsQueryWindow {
    private final NotificationEvents notifications;
    private final Clock clock;

    public ResultsQueryWindow(NotificationEvents notifications, Clock clock) {
        this.notifications = notifications;
        this.clock = clock;
    }

    public record Window(
            LocalDate from,
            LocalDate to,
            String timezone,
            Instant startInclusive,
            Instant endExclusive) {}

    public Window resolve(
            UUID userId, LocalDate from, LocalDate to, String timezone, boolean defaultLast30Days) {
        ZoneId zone;
        if (timezone != null)
            zone =
                    TimeZones.resolveCanonicalZone(timezone)
                            .orElseThrow(() -> invalid("Invalid timezone."));
        else {
            String preferred = null;
            try {
                preferred = notifications.findLearnerTimezone(userId);
            } catch (RuntimeException ignored) {
                /* Preference lookup must not block reports. */
            }
            zone = TimeZones.resolveCanonicalZone(preferred).orElse(ZoneId.of("Asia/Ho_Chi_Minh"));
        }
        if ((from == null) != (to == null)) throw invalid("from and to must be provided together.");
        LocalDate today = LocalDate.now(clock.withZone(zone));
        if (from == null && defaultLast30Days) {
            to = today;
            from = today.minusDays(29);
        }
        if (from == null) return new Window(null, null, zone.getId(), null, null);
        if (from.isAfter(to) || to.isAfter(today) || ChronoUnit.DAYS.between(from, to) > 365)
            throw invalid("Date range must be ordered, not in the future, and at most 366 days.");
        return new Window(
                from,
                to,
                zone.getId(),
                from.atStartOfDay(zone).toInstant(),
                to.plusDays(1).atStartOfDay(zone).toInstant());
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }
}
