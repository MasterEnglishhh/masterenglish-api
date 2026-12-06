package com.masterenglish.api.infrastructure.events;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.infrastructure.events.repository.DeadLetterPublicationRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Retries failed module-event publications and removes old completed ones (ADR-12, T5 §3.M4). */
@Component
@ConditionalOnBooleanProperty(
        name = "app.events.maintenance.enabled",
        havingValue = true,
        matchIfMissing = true)
class EventPublicationMaintenance {

    static final int MAX_COMPLETION_ATTEMPTS = 10;
    static final Duration COMPLETED_RETENTION = Duration.ofDays(7);
    static final Duration DEAD_LETTER_RETENTION = Duration.ofDays(90);
    static final ResubmissionOptions RESUBMISSION =
            ResubmissionOptions.defaults()
                    .withBatchSize(20)
                    .withMaxInFlight(10)
                    .withMinAge(Duration.ofMinutes(1));

    private static final Logger LOG = LoggerFactory.getLogger(EventPublicationMaintenance.class);

    private final FailedEventPublications failed;
    private final CompletedEventPublications completed;
    private final DeadLetterPublicationRepository deadLetters;
    private final Clock clock;
    private final DistributedJobLock distributedJobLock;

    EventPublicationMaintenance(
            FailedEventPublications failed,
            CompletedEventPublications completed,
            DeadLetterPublicationRepository deadLetters,
            Clock clock) {
        this(failed, completed, deadLetters, clock, null);
    }

    @Autowired
    EventPublicationMaintenance(
            FailedEventPublications failed,
            CompletedEventPublications completed,
            DeadLetterPublicationRepository deadLetters,
            Clock clock,
            DistributedJobLock distributedJobLock) {
        this.failed = failed;
        this.completed = completed;
        this.deadLetters = deadLetters;
        this.clock = clock;
        this.distributedJobLock = distributedJobLock;
    }

    @Scheduled(initialDelay = 2, fixedDelay = 5, timeUnit = TimeUnit.MINUTES)
    void resubmitFailed() {
        Runnable task =
                () -> {
                    // Must run first: Modulith retries only the oldest FAILED rows, so exhausted
                    // ones block.
                    int exhausted = deadLetters.moveExhausted(MAX_COMPLETION_ATTEMPTS);
                    if (exhausted > 0) {
                        LOG.error(
                                "Moved {} exhausted event publications to the dead letter table.",
                                exhausted);
                    }
                    failed.resubmit(RESUBMISSION);
                };
        if (distributedJobLock != null) {
            distributedJobLock.runIfAcquired("event-publication-resubmit", task);
            return;
        }
        task.run();
    }

    @Scheduled(cron = "0 30 20 * * *", zone = "UTC") // 03:30 Asia/Ho_Chi_Minh
    void purgeCompleted() {
        Runnable task =
                () -> {
                    completed.deletePublicationsOlderThan(COMPLETED_RETENTION);
                    int purgedDeadLetters =
                            deadLetters.deleteMovedBefore(
                                    clock.instant().minus(DEAD_LETTER_RETENTION));
                    if (purgedDeadLetters > 0) {
                        LOG.info(
                                "Purged {} dead-letter event publications older than {} days.",
                                purgedDeadLetters,
                                DEAD_LETTER_RETENTION.toDays());
                    }
                };
        if (distributedJobLock != null) {
            distributedJobLock.runIfAcquired("event-publication-purge", task);
            return;
        }
        task.run();
    }
}
