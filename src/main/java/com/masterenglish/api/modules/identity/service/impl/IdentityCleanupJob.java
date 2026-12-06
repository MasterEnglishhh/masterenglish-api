package com.masterenglish.api.modules.identity.service.impl;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitEventRepository;
import com.masterenglish.api.modules.identity.repository.AuthRateLimitRepository;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.IntSupplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Cleans expired identity rate-limit, OTP challenge, grant, and session records in small batches.
 */
@Slf4j
@Service
public class IdentityCleanupJob {

    static final int BATCH_SIZE = 1000;
    static final int MAX_BATCHES_PER_TABLE = 20;
    private static final Duration EVENT_RETENTION = Duration.ofDays(1);
    private static final Duration BUCKET_RETENTION = Duration.ofDays(7);
    private static final Duration TOKEN_AND_SESSION_RETENTION = Duration.ofDays(30);

    private final AuthRateLimitEventRepository eventRepository;
    private final AuthRateLimitRepository rateLimitRepository;
    private final AuthSessionRepository sessionRepository;
    private final UserRepository userRepository;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final DistributedJobLock distributedJobLock;

    public IdentityCleanupJob(
            AuthRateLimitEventRepository eventRepository,
            AuthRateLimitRepository rateLimitRepository,
            AuthSessionRepository sessionRepository,
            UserRepository userRepository,
            TransactionTemplate transactionTemplate,
            Clock clock) {
        this(
                eventRepository,
                rateLimitRepository,
                sessionRepository,
                userRepository,
                transactionTemplate,
                clock,
                null);
    }

    @Autowired
    public IdentityCleanupJob(
            AuthRateLimitEventRepository eventRepository,
            AuthRateLimitRepository rateLimitRepository,
            AuthSessionRepository sessionRepository,
            UserRepository userRepository,
            TransactionTemplate transactionTemplate,
            Clock clock,
            DistributedJobLock distributedJobLock) {
        this.eventRepository = Objects.requireNonNull(eventRepository);
        this.rateLimitRepository = Objects.requireNonNull(rateLimitRepository);
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.userRepository = Objects.requireNonNull(userRepository);
        this.transactionTemplate = Objects.requireNonNull(transactionTemplate);
        this.clock = Objects.requireNonNull(clock);
        this.distributedJobLock = distributedJobLock;
    }

    @Scheduled(cron = "0 15 21 * * *", zone = "UTC")
    public void cleanupExpiredRecords() {
        if (distributedJobLock != null) {
            distributedJobLock.runIfAcquired("identity-cleanup", this::runCleanup);
            return;
        }
        runCleanup();
    }

    public CleanupSummary runCleanup() {
        Instant now = clock.instant();
        Instant eventCutoff = now.minus(EVENT_RETENTION);
        Instant bucketCutoff = now.minus(BUCKET_RETENTION);
        Instant archiveCutoff = now.minus(TOKEN_AND_SESSION_RETENTION);

        int deletedEvents =
                drainBatches(() -> eventRepository.deleteExpiredEvents(eventCutoff, BATCH_SIZE));
        int deletedBuckets =
                drainBatches(
                        () -> rateLimitRepository.deleteStaleRateLimits(bucketCutoff, BATCH_SIZE));
        // Delete child references (registration_requests, password_reset_grants) before
        // otp_challenges.
        int deletedRegistrations =
                drainBatches(
                        () ->
                                userRepository.deleteExpiredRegistrationRequests(
                                        archiveCutoff, BATCH_SIZE));
        int deletedResetGrants =
                drainBatches(
                        () -> userRepository.deleteExpiredResetGrants(archiveCutoff, BATCH_SIZE));
        int deletedOtpChallenges =
                drainBatches(
                        () -> userRepository.deleteExpiredOtpChallenges(archiveCutoff, BATCH_SIZE));
        // Deleting auth_sessions cascades refresh_tokens via ON DELETE CASCADE.
        int deletedSessions =
                drainBatches(
                        () -> sessionRepository.deleteExpiredSessions(archiveCutoff, BATCH_SIZE));

        CleanupSummary summary =
                new CleanupSummary(
                        deletedEvents,
                        deletedBuckets,
                        deletedRegistrations,
                        deletedResetGrants,
                        deletedOtpChallenges,
                        deletedSessions);
        if (summary.totalDeleted() > 0) {
            log.info(
                    "Identity cleanup removed rateLimitEvents={}, rateLimitBuckets={}, registrationRequests={}, resetGrants={}, otpChallenges={}, sessions={}",
                    deletedEvents,
                    deletedBuckets,
                    deletedRegistrations,
                    deletedResetGrants,
                    deletedOtpChallenges,
                    deletedSessions);
        }
        return summary;
    }

    private int drainBatches(IntSupplier deleteBatch) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES_PER_TABLE; i++) {
            Integer deleted = transactionTemplate.execute(status -> deleteBatch.getAsInt());
            int count = deleted != null ? deleted : 0;
            total += count;
            if (count < BATCH_SIZE) {
                break;
            }
        }
        return total;
    }

    public record CleanupSummary(
            int rateLimitEvents,
            int rateLimitBuckets,
            int registrationRequests,
            int resetGrants,
            int otpChallenges,
            int sessions) {
        public int totalDeleted() {
            return rateLimitEvents
                    + rateLimitBuckets
                    + registrationRequests
                    + resetGrants
                    + otpChallenges
                    + sessions;
        }
    }
}
