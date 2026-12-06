package com.masterenglish.api.modules.vocabulary.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

class TypingSessionCleanupJobTests {

    private static final Instant NOW = Instant.parse("2026-12-06T22:00:00Z");

    @Test
    void runCleanup_deletesAbandonedSessionsInBatchesWith24HourCutoff() {
        TypingSessionRepository repository = mock(TypingSessionRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(repository.deleteAbandonedInProgressBatch(
                        eq(NOW.minus(TypingSessionCleanupJob.ABANDONED_AGE)),
                        eq(TypingSessionCleanupJob.BATCH_SIZE)))
                .thenReturn(TypingSessionCleanupJob.BATCH_SIZE, 120);

        TypingSessionCleanupJob job =
                new TypingSessionCleanupJob(
                        repository,
                        new TransactionTemplate(txManager),
                        Clock.fixed(NOW, ZoneOffset.UTC));

        int deleted = job.runCleanup();

        assertThat(deleted).isEqualTo(TypingSessionCleanupJob.BATCH_SIZE + 120);
        verify(repository, times(2))
                .deleteAbandonedInProgressBatch(
                        NOW.minus(TypingSessionCleanupJob.ABANDONED_AGE),
                        TypingSessionCleanupJob.BATCH_SIZE);
    }

    @Test
    void cleanupAbandonedSessions_acquiresDistributedJobLock() {
        TypingSessionRepository repository = mock(TypingSessionRepository.class);
        PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(repository.deleteAbandonedInProgressBatch(any(), anyInt())).thenReturn(0);
        DistributedJobLock lock = mock(DistributedJobLock.class);

        TypingSessionCleanupJob job =
                new TypingSessionCleanupJob(
                        repository,
                        new TransactionTemplate(txManager),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        lock);

        job.cleanupAbandonedSessions();

        verify(lock).runIfAcquired(eq("typing-session-cleanup"), any());
    }
}
