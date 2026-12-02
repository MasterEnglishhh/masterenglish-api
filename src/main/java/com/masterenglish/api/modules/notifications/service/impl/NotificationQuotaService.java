package com.masterenglish.api.modules.notifications.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.NotificationEvents.QuotaPolicy;
import com.masterenglish.api.common.events.NotificationEvents.QuotaPolicyRequested;
import com.masterenglish.api.common.events.NotificationEvents.QuotaPolicyUpdateRequested;
import com.masterenglish.api.common.events.NotificationEvents.QuotaUsage;
import com.masterenglish.api.common.events.NotificationEvents.QuotaUsageRequested;
import com.masterenglish.api.modules.notifications.entity.NotificationQuotaPolicy;
import com.masterenglish.api.modules.notifications.repository.NotificationQuotaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
class NotificationQuotaService {
    private final NotificationQuotaRepository repo;
    private final ContentEvents content;
    private final Clock clock;
    private final ObjectMapper json;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserveInApp(UUID learner) {
        var policy = repo.lockPolicyForReservation();
        int limit = policy.getUserDailyInAppLimit();
        return limit > 0 && repo.reserveInApp(day(clock.instant()), learner, limit) == 1;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserveEmail(UUID learner) {
        var policy = repo.lockPolicyForReservation();
        LocalDate utcDay = day(clock.instant());
        int userLimit = policy.getUserDailyEmailLimit();
        int globalLimit = policy.getGlobalDailyEmailLimit();
        // All callers hold this learner's preference row lock, so the read and increment
        // are serialized for that user. The bounded global upsert serializes across users.
        if (userLimit == 0
                || globalLimit == 0
                || repo.userEmailUsage(utcDay, learner).orElse(0) >= userLimit
                || repo.reserveGlobalEmail(utcDay, globalLimit) == 0) return false;
        repo.incrementUserEmail(utcDay, learner);
        return true;
    }

    @EventListener
    void on(QuotaPolicyRequested event) {
        event.reply().complete(view(repo.findById((short) 1).orElseThrow()));
    }

    @EventListener
    void on(QuotaUsageRequested event) {
        LocalDate utcDay = day(clock.instant());
        var used = repo.usage(utcDay);
        event.reply()
                .complete(
                        new QuotaUsage(utcDay, used.getInAppCreated(), used.getEmailDispatches()));
    }

    @Transactional
    @EventListener
    public void on(QuotaPolicyUpdateRequested event) {
        QuotaPolicy after = event.policy();
        if (after.userDailyEmailLimit() < 0
                || after.userDailyEmailLimit() > 100
                || after.userDailyInAppLimit() < 0
                || after.userDailyInAppLimit() > 1000
                || after.globalDailyEmailLimit() < 0
                || after.globalDailyEmailLimit() > 1000000) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Notification quota is outside the accepted range.");
        }
        var entity = repo.lockPolicyForUpdate();
        var before = view(entity);
        entity.change(
                after.userDailyEmailLimit(),
                after.userDailyInAppLimit(),
                after.globalDailyEmailLimit());
        content.recordAuditLog(
                event.actor(),
                "NOTIFICATION_QUOTA_UPDATED",
                "NOTIFICATION_POLICY",
                null,
                json.valueToTree(Map.of("before", before, "after", after)).toString(),
                "Cập nhật quota thông báo");
        event.reply().complete(after);
    }

    private static QuotaPolicy view(NotificationQuotaPolicy policy) {
        return new QuotaPolicy(
                policy.getUserDailyEmailLimit(),
                policy.getUserDailyInAppLimit(),
                policy.getGlobalDailyEmailLimit());
    }

    private static LocalDate day(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC);
    }
}
