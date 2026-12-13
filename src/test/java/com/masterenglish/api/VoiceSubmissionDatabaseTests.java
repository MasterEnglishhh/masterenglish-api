package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.modules.learning.entity.VocabVoiceSubmission;
import com.masterenglish.api.modules.learning.repository.VocabVoiceSubmissionRepository;
import com.masterenglish.api.modules.learning.service.VoiceSubmissionService;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class VoiceSubmissionDatabaseTests {
    @Autowired private VocabVoiceSubmissionRepository repository;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private VoiceSubmissionService voiceSubmissions;

    private UUID createUser() {
        UUID userId = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)
                VALUES (?, ?, 'test-hash', 'Voice', 'Test', 'ACTIVE', NOW())
                """,
                userId,
                "voice-" + userId + "@example.invalid");
        return userId;
    }

    @Test
    void uploadLimitUsesRollingHourAndRetainsOnlyRecentAttempts() {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        tx -> {
                            UUID userId = createUser();
                            Instant start = Instant.parse("2026-01-01T00:00:00Z");
                            for (int i = 0; i < 29; i++) {
                                assertThat(
                                                repository.reserveUpload(
                                                        userId, start, start.minusSeconds(3600)))
                                        .isEqualTo(1);
                            }
                            Instant later = start.plusSeconds(59 * 60);
                            assertThat(
                                            repository.reserveUpload(
                                                    userId, later, later.minusSeconds(3600)))
                                    .isEqualTo(1);
                            assertThat(
                                            repository.reserveUpload(
                                                    userId, later, later.minusSeconds(3600)))
                                    .isZero();
                            Instant expired = start.plusSeconds(3601);
                            assertThat(
                                            repository.reserveUpload(
                                                    userId, expired, expired.minusSeconds(3600)))
                                    .isEqualTo(1);
                            assertThat(
                                            jdbc.queryForObject(
                                                    "SELECT cardinality(uploaded_at) FROM vocab_voice_upload_limits WHERE user_id = ?",
                                                    Integer.class,
                                                    userId))
                                    .isEqualTo(2);
                            tx.setRollbackOnly();
                        });
    }

    @Test
    void reviewTimestampSurvivesDatabaseRoundTripAndAllowsRegrading() {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(
                        tx -> {
                            UUID userId = createUser();
                            UUID wordId = UUID.randomUUID();
                            UUID revisionId = UUID.randomUUID();
                            jdbc.update(
                                    "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'WORD', ?)",
                                    wordId,
                                    userId);
                            jdbc.update(
                                    """
                    INSERT INTO content_revisions (id, content_item_id, version_no, snapshot, status,
                        created_by, reviewed_by, reviewed_at, published_at)
                    VALUES (?, ?, 1, '{}', 'PUBLISHED', ?, ?, NOW(), NOW())
                    """,
                                    revisionId,
                                    wordId,
                                    userId,
                                    userId);
                            jdbc.update(
                                    "UPDATE content_items SET published_revision_id = ? WHERE id = ?",
                                    revisionId,
                                    wordId);
                            jdbc.update(
                                    "INSERT INTO words (id, published_revision_id, lemma) VALUES (?, ?, 'voice-test')",
                                    wordId,
                                    revisionId);
                            var submission =
                                    repository.saveAndFlush(
                                            new VocabVoiceSubmission(
                                                    UUID.randomUUID(),
                                                    userId,
                                                    wordId,
                                                    "voice-test/" + UUID.randomUUID(),
                                                    "audio/webm",
                                                    8,
                                                    1000,
                                                    Instant.parse(
                                                            "2026-01-01T00:00:00.123456789Z")));
                            Instant stored =
                                    jdbc.queryForObject(
                                                    "SELECT updated_at FROM vocab_voice_submissions WHERE id = ?",
                                                    Timestamp.class,
                                                    submission.getId())
                                            .toInstant();
                            assertThat(submission.getUpdatedAt()).isEqualTo(stored);
                            var graded =
                                    voiceSubmissions.reviewSubmission(
                                            submission.getId(), userId, "PASS", "", stored);
                            Instant updated =
                                    jdbc.queryForObject(
                                                    "SELECT updated_at FROM vocab_voice_submissions WHERE id = ?",
                                                    Timestamp.class,
                                                    submission.getId())
                                            .toInstant();
                            assertThat(graded.updatedAt()).isEqualTo(updated);
                            var regraded =
                                    voiceSubmissions.reviewSubmission(
                                            submission.getId(),
                                            userId,
                                            "NEEDS_PRACTICE",
                                            "",
                                            graded.updatedAt());
                            assertThat(regraded.status()).isEqualTo("NEEDS_PRACTICE");
                            tx.setRollbackOnly();
                        });
    }

    @Test
    void concurrentRequestsCannotReserveMoreThanThirtyUploads() throws Exception {
        UUID userId = createUser();
        Instant now = Instant.now();
        try (var executor = Executors.newFixedThreadPool(8)) {
            var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 36; i++) {
                results.add(
                        executor.submit(
                                () ->
                                        new TransactionTemplate(transactionManager)
                                                .execute(
                                                        tx ->
                                                                repository.reserveUpload(
                                                                        userId,
                                                                        now,
                                                                        now.minusSeconds(3600)))));
            }
            int accepted = 0;
            for (var result : results) accepted += result.get(15, TimeUnit.SECONDS);
            assertThat(accepted).isEqualTo(30);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT cardinality(uploaded_at) FROM vocab_voice_upload_limits WHERE user_id = ?",
                                    Integer.class,
                                    userId))
                    .isEqualTo(30);
        } finally {
            jdbc.update("DELETE FROM users WHERE id = ?", userId);
        }
    }
}
