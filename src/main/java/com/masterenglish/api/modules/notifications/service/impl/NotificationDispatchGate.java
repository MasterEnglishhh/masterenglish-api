package com.masterenglish.api.modules.notifications.service.impl;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.time.TimeZones;
import com.masterenglish.api.modules.notifications.entity.Notification;
import com.masterenglish.api.modules.notifications.entity.NotificationDelivery;
import com.masterenglish.api.modules.notifications.entity.NotificationPreference;
import com.masterenglish.api.modules.notifications.entity.NotificationType;
import com.masterenglish.api.modules.notifications.repository.NotificationPreferenceRepository;
import com.masterenglish.api.modules.notifications.repository.ReminderRuleRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class NotificationDispatchGate {
    private final NotificationPreferenceRepository preferences;
    private final ReminderRuleRepository rules;
    private final IdentityEvents identity;
    private final ContentEvents content;
    private final NotificationQuotaService quota;
    private final Clock clock;

    enum Decision {
        AUTHORIZED,
        DENIED,
        RECLAIM_AFTER_EXPIRY
    }

    Decision authorize(Notification notice, NotificationDelivery delivery) {
        var type = notice.getType();
        if (type == NotificationType.SYSTEM || type == NotificationType.SECURITY)
            return Decision.AUTHORIZED;
        var preference = preferences.findForUpdate(notice.getUserId()).orElse(null);
        if (preference == null || !preference.isEmailEnabled())
            return deny(delivery, "EMAIL_OPTED_OUT");
        if (type == NotificationType.CONTENT_NEW && !preference.isContentNotificationsEnabled()) {
            return deny(delivery, "CONTENT_OPTED_OUT");
        }
        identity.verifyAndLockUser(notice.getUserId());
        String current =
                (type == NotificationType.CONTENT_NEW
                                ? identity.findActiveLearnerEmails(Set.of(notice.getUserId()))
                                : identity.findActiveEmails(Set.of(notice.getUserId())))
                        .get(notice.getUserId());
        if (current == null) return deny(delivery, "USER_INACTIVE");
        if (!current.equalsIgnoreCase(delivery.getRecipientAddress())) {
            return deny(delivery, "RECIPIENT_CHANGED");
        }
        if (type == NotificationType.CONTENT_NEW) {
            if (!contentPublished(notice)) return deny(delivery, "CONTENT_UNAVAILABLE");
        } else if (notice.getReminderRuleId() == null
                || !rules.findForDispatch(notice.getReminderRuleId())
                        .map(rule -> rule.isEnabled())
                        .orElse(false)) {
            return deny(delivery, "RULE_DISABLED");
        }
        var zone = TimeZones.resolveCanonicalZone(preference.getTimezone()).orElse(null);
        if (zone == null) return deny(delivery, "INVALID_TIMEZONE");

        Instant checkedAt = clock.instant();
        if (!withinSendWindow(notice, delivery, preference, zone, checkedAt))
            return Decision.DENIED;
        boolean reserved = quota.reserveEmail(notice.getUserId());

        Instant reservedAt = clock.instant();
        // A quota lock can span a UTC day boundary or the start of quiet hours.
        if (!checkedAt
                .truncatedTo(ChronoUnit.DAYS)
                .equals(reservedAt.truncatedTo(ChronoUnit.DAYS))) {
            return Decision.RECLAIM_AFTER_EXPIRY;
        }
        if (!withinSendWindow(notice, delivery, preference, zone, reservedAt)) {
            return reserved ? Decision.RECLAIM_AFTER_EXPIRY : Decision.DENIED;
        }
        return reserved ? Decision.AUTHORIZED : deny(delivery, "EMAIL_QUOTA_EXCEEDED");
    }

    private boolean withinSendWindow(
            Notification notice,
            NotificationDelivery delivery,
            NotificationPreference preference,
            ZoneId zone,
            Instant now) {
        var local = now.atZone(zone);
        Instant expiry =
                notice.getType() == NotificationType.CONTENT_NEW
                        ? notice.getCreatedAt().plus(Duration.ofHours(24))
                        : notice.getCreatedAt()
                                .atZone(zone)
                                .toLocalDate()
                                .plusDays(1)
                                .atStartOfDay(zone)
                                .toInstant();
        if (!now.isBefore(expiry)) {
            delivery.markFailed("STALE_NOTIFICATION", now);
            return false;
        }
        if (ReminderPlannerImpl.inQuietHours(
                local.toLocalTime(),
                preference.getQuietHoursStart(),
                preference.getQuietHoursEnd())) {
            Instant next = now.plus(Duration.ofMinutes(15));
            if (next.isBefore(expiry)) {
                delivery.scheduleRetry("QUIET_HOURS", next, now);
            } else {
                delivery.markFailed("QUIET_HOURS_EXPIRED", now);
            }
            return false;
        }
        return true;
    }

    private boolean contentPublished(Notification notice) {
        String[] key = notice.getDedupeKey().split(":");
        if (key.length != 4 || !Set.of("DECK", "GRAMMAR_LESSON", "PRACTICE_SET").contains(key[2])) {
            return false;
        }
        try {
            return content.lockPublishedForNotification(UUID.fromString(key[3]), key[2]);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private Decision deny(NotificationDelivery delivery, String code) {
        delivery.markFailed(code, clock.instant());
        return Decision.DENIED;
    }
}
