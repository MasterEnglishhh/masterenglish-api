package com.masterenglish.api.modules.identity.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitEventRepository;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitRepository;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class IdentityCleanupJobTests {

    @Test
    void cleanupExpiredRecords_skipsWhenAnotherReplicaHoldsAdvisoryLock() {
        AuthRateLimitEventRepository eventRepo = mock(AuthRateLimitEventRepository.class);
        AuthRateLimitRepository rateLimitRepo = mock(AuthRateLimitRepository.class);
        AuthSessionRepository sessionRepo = mock(AuthSessionRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        TransactionTemplate tx = mock(TransactionTemplate.class);
        DistributedJobLock lock = mock(DistributedJobLock.class);
        when(lock.runIfAcquired(eq("identity-cleanup"), any())).thenReturn(false);

        IdentityCleanupJob job =
                new IdentityCleanupJob(
                        eventRepo,
                        rateLimitRepo,
                        sessionRepo,
                        userRepo,
                        tx,
                        Clock.fixed(Instant.parse("2026-12-06T03:00:00Z"), ZoneOffset.UTC),
                        lock);

        job.cleanupExpiredRecords();

        verify(lock).runIfAcquired(eq("identity-cleanup"), any());
        verify(eventRepo, never()).deleteExpiredEvents(any(), eq(IdentityCleanupJob.BATCH_SIZE));
    }

    @Test
    void runCleanup_drainsEachTableAndReturnsSummary() {
        AuthRateLimitEventRepository eventRepo = mock(AuthRateLimitEventRepository.class);
        AuthRateLimitRepository rateLimitRepo = mock(AuthRateLimitRepository.class);
        AuthSessionRepository sessionRepo = mock(AuthSessionRepository.class);
        UserRepository userRepo = mock(UserRepository.class);
        TransactionTemplate mockTx = mock(TransactionTemplate.class);
        when(mockTx.execute(any()))
                .thenAnswer(
                        inv -> {
                            org.springframework.transaction.support.TransactionCallback<?> cb =
                                    inv.getArgument(0);
                            return cb.doInTransaction(null);
                        });

        when(eventRepo.deleteExpiredEvents(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(IdentityCleanupJob.BATCH_SIZE, 12);
        when(rateLimitRepo.deleteStaleRateLimits(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(3);
        when(userRepo.deleteExpiredRegistrationRequests(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(1);
        when(userRepo.deleteExpiredResetGrants(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(2);
        when(userRepo.deleteExpiredOtpChallenges(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(4);
        when(sessionRepo.deleteExpiredSessions(any(), eq(IdentityCleanupJob.BATCH_SIZE)))
                .thenReturn(5);

        IdentityCleanupJob job =
                new IdentityCleanupJob(
                        eventRepo,
                        rateLimitRepo,
                        sessionRepo,
                        userRepo,
                        mockTx,
                        Clock.fixed(Instant.parse("2026-12-06T03:00:00Z"), ZoneOffset.UTC),
                        null);

        IdentityCleanupJob.CleanupSummary summary = job.runCleanup();
        assertThat(summary.rateLimitEvents()).isEqualTo(IdentityCleanupJob.BATCH_SIZE + 12);
        assertThat(summary.rateLimitBuckets()).isEqualTo(3);
        assertThat(summary.registrationRequests()).isEqualTo(1);
        assertThat(summary.resetGrants()).isEqualTo(2);
        assertThat(summary.otpChallenges()).isEqualTo(4);
        assertThat(summary.sessions()).isEqualTo(5);
    }
}
