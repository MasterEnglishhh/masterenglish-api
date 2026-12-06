package com.masterenglish.api.modules.vocabulary.service.impl;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Cleans abandoned IN_PROGRESS Word Strike sessions older than 24 hours in bounded batches. */
@Slf4j
@Service
public class TypingSessionCleanupJob {

    static final int BATCH_SIZE = 500;
    static final int MAX_BATCHES = 20;
    static final Duration ABANDONED_AGE = Duration.ofHours(24);

    private final TypingSessionRepository sessionRepository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final DistributedJobLock distributedJobLock;

    public TypingSessionCleanupJob(
            TypingSessionRepository sessionRepository,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this(sessionRepository, transactionTemplate, clock, null);
    }

    @Autowired
    public TypingSessionCleanupJob(
            TypingSessionRepository sessionRepository,
            TransactionTemplate transactionTemplate,
            Clock clock,
            @Autowired(required = false) DistributedJobLock distributedJobLock) {
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate);
        this.clock = Objects.requireNonNull(clock);
        this.distributedJobLock = distributedJobLock;
    }

    @Scheduled(cron = "0 0 22 * * *", zone = "UTC")
    public void cleanupAbandonedSessions() {
        if (distributedJobLock != null) {
            distributedJobLock.runIfAcquired("typing-session-cleanup", this::runCleanup);
            return;
        }
        runCleanup();
    }

    public int runCleanup() {
        Instant cutoff = clock.instant().minus(ABANDONED_AGE);
        int totalDeleted = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            Integer deleted =
                    transactionTemplate.execute(
                            status ->
                                    sessionRepository.deleteAbandonedInProgressBatch(
                                            cutoff, BATCH_SIZE));
            int batchDeleted = deleted == null ? 0 : deleted;
            totalDeleted += batchDeleted;
            if (batchDeleted < BATCH_SIZE) {
                break;
            }
        }
        if (totalDeleted > 0) {
            log.info("Cleaned up {} abandoned Word Strike sessions.", totalDeleted);
        }
        return totalDeleted;
    }
}
