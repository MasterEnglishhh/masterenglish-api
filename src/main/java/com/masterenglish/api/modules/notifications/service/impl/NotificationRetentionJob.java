package com.masterenglish.api.modules.notifications.service.impl;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.modules.notifications.repository.NotificationDeliveryRepository;
import com.masterenglish.api.modules.notifications.repository.NotificationRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.IntSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Purges old completed notification deliveries and read notifications in bounded batches so the
 * notification tables do not grow without bound.
 */
@Slf4j
@Component
@ConditionalOnBooleanProperty("notification.scheduler.enabled")
class NotificationRetentionJob {

    private static final int BATCH_SIZE = 1000;
    private static final int MAX_BATCHES_PER_RUN = 20;

    private final NotificationDeliveryRepository deliveryRepository;
    private final NotificationRepository notificationRepository;
    private final TransactionTemplate transactionTemplate;
    private final DistributedJobLock distributedJobLock;
    private final Clock clock;
    private final Duration retentionPeriod;

    NotificationRetentionJob(
            NotificationDeliveryRepository deliveryRepository,
            NotificationRepository notificationRepository,
            TransactionTemplate transactionTemplate,
            DistributedJobLock distributedJobLock,
            Clock clock,
            @Value("${notification.retention-days:90}") long retentionDays) {
        this.deliveryRepository =
                Objects.requireNonNull(deliveryRepository, "deliveryRepository must not be null");
        this.notificationRepository =
                Objects.requireNonNull(
                        notificationRepository, "notificationRepository must not be null");
        this.transactionTemplate =
                Objects.requireNonNull(transactionTemplate, "transactionTemplate must not be null");
        this.distributedJobLock =
                Objects.requireNonNull(distributedJobLock, "distributedJobLock must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.retentionPeriod = Duration.ofDays(Math.max(7L, retentionDays));
    }

    @Scheduled(cron = "0 45 21 * * *", zone = "UTC")
    void purgeOldRecords() {
        distributedJobLock.runIfAcquired("notification-retention", this::runPurge);
    }

    void runPurge() {
        Instant cutoff = Instant.now(clock).minus(retentionPeriod);
        int deletedDeliveries =
                drainBatches(
                        () ->
                                deliveryRepository.deleteFinishedDeliveriesBefore(
                                        cutoff, BATCH_SIZE));
        int deletedInAppDeliveries =
                drainBatches(
                        () ->
                                deliveryRepository.deleteInAppDeliveriesForReadNotificationsBefore(
                                        cutoff, BATCH_SIZE));
        int deletedNotifications =
                drainBatches(
                        () ->
                                notificationRepository.deleteReadNotificationsBefore(
                                        cutoff, BATCH_SIZE));
        if (deletedDeliveries > 0 || deletedInAppDeliveries > 0 || deletedNotifications > 0) {
            log.info(
                    "Purged {} finished deliveries, {} read in-app deliveries, and {} read notifications older than {} days",
                    deletedDeliveries,
                    deletedInAppDeliveries,
                    deletedNotifications,
                    retentionPeriod.toDays());
        }
    }

    private int drainBatches(IntSupplier batchDelete) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_RUN; i++) {
            Integer deleted = transactionTemplate.execute(status -> batchDelete.getAsInt());
            int count = deleted != null ? deleted : 0;
            total += count;
            if (count < BATCH_SIZE) {
                break;
            }
        }
        return total;
    }
}
