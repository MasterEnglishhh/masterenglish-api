package com.masterenglish.api.modules.notifications.service.impl;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.time.TimeZones;
import com.masterenglish.api.modules.notifications.entity.Notification;
import com.masterenglish.api.modules.notifications.entity.NotificationDelivery;
import com.masterenglish.api.modules.notifications.entity.NotificationType;
import com.masterenglish.api.modules.notifications.repository.NotificationPreferenceRepository;
import com.masterenglish.api.modules.notifications.repository.ReminderRuleRepository;
import java.time.Duration;
import java.time.Instant;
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

    boolean authorize(Notification notice, NotificationDelivery delivery, Instant now) {
        var type = notice.getType();
        if (type == NotificationType.SYSTEM || type == NotificationType.SECURITY) return true;
        var preference = preferences.findForUpdate(notice.getUserId()).orElse(null);
        if (preference == null || !preference.isEmailEnabled())
            return fail(delivery, "EMAIL_OPTED_OUT", now);
        if (type == NotificationType.CONTENT_NEW && !preference.isContentNotificationsEnabled()) {
            return fail(delivery, "CONTENT_OPTED_OUT", now);
        }
        identity.verifyAndLockUser(notice.getUserId());
        String current =
                (type == NotificationType.CONTENT_NEW
                                ? identity.findActiveLearnerEmails(Set.of(notice.getUserId()))
                                : identity.findActiveEmails(Set.of(notice.getUserId())))
                        .get(notice.getUserId());
        if (current == null) return fail(delivery, "USER_INACTIVE", now);
        if (!current.equalsIgnoreCase(delivery.getRecipientAddress())) {
            return fail(delivery, "RECIPIENT_CHANGED", now);
        }
        if (type == NotificationType.CONTENT_NEW) {
            if (!contentPublished(notice)) return fail(delivery, "CONTENT_UNAVAILABLE", now);
        } else if (notice.getReminderRuleId() == null
                || !rules.findForDispatch(notice.getReminderRuleId())
                        .map(rule -> rule.isEnabled())
                        .orElse(false)) {
            return fail(delivery, "RULE_DISABLED", now);
        }
        var zone = TimeZones.resolveCanonicalZone(preference.getTimezone()).orElse(null);
        if (zone == null) return fail(delivery, "INVALID_TIMEZONE", now);
        var local = now.atZone(zone);
        Instant expiry =
                type == NotificationType.CONTENT_NEW
                        ? notice.getCreatedAt().plus(Duration.ofHours(24))
                        : notice.getCreatedAt()
                                .atZone(zone)
                                .toLocalDate()
                                .plusDays(1)
                                .atStartOfDay(zone)
                                .toInstant();
        if (!now.isBefore(expiry)) return fail(delivery, "STALE_NOTIFICATION", now);
        if (ReminderPlannerImpl.inQuietHours(
                local.toLocalTime(),
                preference.getQuietHoursStart(),
                preference.getQuietHoursEnd())) {
            Instant next = now.plus(Duration.ofMinutes(15));
            if (!next.isBefore(expiry)) return fail(delivery, "QUIET_HOURS_EXPIRED", now);
            delivery.scheduleRetry("QUIET_HOURS", next, now);
            return false;
        }
        return quota.reserveEmail(notice.getUserId())
                || fail(delivery, "EMAIL_QUOTA_EXCEEDED", now);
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

    private boolean fail(NotificationDelivery delivery, String code, Instant now) {
        delivery.markFailed(code, now);
        return false;
    }
}
