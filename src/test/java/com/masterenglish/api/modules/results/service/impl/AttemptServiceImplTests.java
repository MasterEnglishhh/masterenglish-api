package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.LockAttemptRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ReplayRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultAnswerRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.SavedAnswerRow;
import com.masterenglish.api.modules.results.service.AttemptRateLimitStore;
import com.masterenglish.api.modules.results.service.LockedAttempt;
import com.masterenglish.api.modules.results.service.StartResult;
import com.masterenglish.api.modules.results.service.SubmitReason;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

class AttemptServiceImplTests {

    private static final Instant NOW = Instant.parse("2026-11-28T10:00:00Z");

    @Test
    void attemptsC20DoesNotTriggerReplay() {
        var c20ByName =
                new DataIntegrityViolationException(
                        "constraint violation",
                        new ConstraintViolationException(
                                "insert failed",
                                new SQLException("violates check constraint \"attempts_c20\""),
                                "attempts_c20"));
        var c23ByMsg =
                new DataIntegrityViolationException(
                        "ERROR: new row violates check constraint \"attempts_c23\"",
                        new SQLException("violates check constraint \"attempts_c23\""));
        var c2ByName =
                new DataIntegrityViolationException(
                        "unique violation",
                        new ConstraintViolationException(
                                "insert failed",
                                new SQLException(
                                        "duplicate key value violates unique constraint \"attempts_c2\""),
                                "attempts_c2"));
        var c2ByMsgOnly =
                new DataIntegrityViolationException(
                        "duplicate key",
                        new SQLException(
                                "duplicate key value violates unique constraint \"attempts_c2\""));

        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c20ByName)).isFalse();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c23ByMsg)).isFalse();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c2ByName)).isTrue();
        assertThat(AttemptServiceImpl.isAttemptsC2Violation(c2ByMsgOnly)).isTrue();
    }

    @Test
    void attemptRateLimiterEnforcesStartAndSubmitCapsAndRecoversAfterWindow() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        Clock clock =
                new Clock() {
                    @Override
                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(ZoneId zone) {
                        return this;
                    }

                    @Override
                    public Instant instant() {
                        return now.get();
                    }
                };

        AttemptRateLimiter limiter = new AttemptRateLimiter(clock, 2, 3, Duration.ofSeconds(60));
        UUID userId = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID();

        limiter.checkStart(userId);
        now.set(now.get().plusSeconds(10));
        limiter.checkStart(userId);

        assertThatThrownBy(() -> limiter.checkStart(userId))
                .isInstanceOfSatisfying(
                        RateLimitExceededException.class,
                        ex -> assertThat(ex.getRetryAfterSeconds()).isEqualTo(50));

        // Submit budget is independent and unaffected by start throttling; other users unaffected.
        limiter.checkStart(otherUser);
        limiter.checkSubmit(userId);
        limiter.checkSubmit(userId);
        limiter.checkSubmit(userId);
        assertThatThrownBy(() -> limiter.checkSubmit(userId))
                .isInstanceOf(RateLimitExceededException.class);

        now.set(now.get().plusSeconds(51));
        limiter.checkStart(userId);
    }

    @Test
    void getReleasesReadOnlyTransactionBeforeMappingAndIgnoresMetaAndLegacyBackfill() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        UUID optionId = UUID.randomUUID();

        AttemptHeaderRow header = mock(AttemptHeaderRow.class);
        when(header.getId()).thenReturn(attemptId);
        when(header.getCategory()).thenReturn("TOEIC");
        when(header.getSourceType()).thenReturn("PRACTICE_SET");
        when(header.getSourceSetId()).thenReturn(UUID.randomUUID());
        when(header.getStatus()).thenReturn("IN_PROGRESS");
        when(header.getAttemptMode()).thenReturn("PRACTICE");
        when(header.getTotalCount()).thenReturn(1);
        when(header.getStartedAt()).thenReturn(NOW.minusSeconds(60));
        when(header.getLastActiveAt()).thenReturn(NOW);
        when(header.getDeadlineAt()).thenReturn(NOW.plusSeconds(300));
        when(header.getTopicIds()).thenReturn(new UUID[0]);

        PublicGroupRow groupRow = mock(PublicGroupRow.class);
        when(groupRow.getId()).thenReturn(groupId);
        when(groupRow.getOrdinal()).thenReturn(1);
        when(groupRow.getPartNumber()).thenReturn(3);
        when(groupRow.getPublicJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"group_type\":\"CONVERSATION\",\"title\":\"G1\",\"speaker_count\":2,"
                                    + "\"materials\":[{\"material_key\":\"passage\",\"material_type\":\"TABLE\","
                                    + "\"position\":1,\"body\":{\"headers\":[\"A\",\"B\"],\"count\":2}}]}";
                        });

        PublicQuestionRow questionRow = mock(PublicQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getGroupSnapshotId()).thenReturn(groupId);
        when(questionRow.getPartNumber()).thenReturn(3);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Where?\",\"refs\":[{\"material_key\":\"passage\"}],"
                                    + "\"materials\":[],\"meta\":{\"topic_ids\":[\"secret-topic\"]},"
                                    + "\"legacy_backfill\":true}";
                        });

        PublicOptionRow optionRow = mock(PublicOptionRow.class);
        when(optionRow.getSnapshotId()).thenReturn(questionSnapId);
        when(optionRow.getId()).thenReturn(optionId);
        when(optionRow.getLabel()).thenReturn("A");
        when(optionRow.getBody()).thenReturn("At the office.");

        SavedAnswerRow answerRow = mock(SavedAnswerRow.class);
        when(answerRow.getSnapshotId()).thenReturn(questionSnapId);
        when(answerRow.getSelectedOptionId()).thenReturn(optionId);
        when(answerRow.getVersion()).thenReturn(1);

        when(attempts.findHeader(attemptId, userId)).thenReturn(Optional.of(header));
        when(attempts.findPublicGroups(attemptId)).thenReturn(List.of(groupRow));
        when(attempts.findPublicQuestions(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findPublicOptions(attemptId)).thenReturn(List.of(optionRow));
        when(attempts.findSavedAnswers(attemptId)).thenReturn(List.of(answerRow));

        ActiveAttemptResponse response = service.get(userId, attemptId);

        assertThat(txManager.readOnlyFlags).containsExactly(true);
        assertThat(txManager.committedCount).isEqualTo(1);
        assertThat(txManager.inTransaction.get()).isFalse();
        assertThat(response.groups().getFirst().materials().getFirst().body().path("count").asInt())
                .isEqualTo(2);
        String serialized = JsonMapper.builder().build().writeValueAsString(response);
        assertThat(serialized).doesNotContain("secret-topic").doesNotContain("legacy_backfill");
    }

    @Test
    void getOverdueGradesInWriteTxAndReleasesBeforeMapping() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        Instant pastDeadline = NOW.minusSeconds(30);

        AttemptHeaderRow overdueHeader = mock(AttemptHeaderRow.class);
        when(overdueHeader.getStatus()).thenReturn("IN_PROGRESS");
        when(overdueHeader.getDeadlineAt()).thenReturn(pastDeadline);

        AttemptHeaderRow submittedHeader = mock(AttemptHeaderRow.class);
        when(submittedHeader.getId()).thenReturn(attemptId);
        when(submittedHeader.getCategory()).thenReturn("GRAMMAR");
        when(submittedHeader.getSourceType()).thenReturn("GRAMMAR_TOPIC");
        when(submittedHeader.getSourceTopicId()).thenReturn(UUID.randomUUID());
        when(submittedHeader.getStatus()).thenReturn("SUBMITTED");
        when(submittedHeader.getAttemptMode()).thenReturn("PRACTICE");
        when(submittedHeader.getTotalCount()).thenReturn(1);
        when(submittedHeader.getStartedAt()).thenReturn(NOW.minusSeconds(600));
        when(submittedHeader.getLastActiveAt()).thenReturn(NOW);
        when(submittedHeader.getDeadlineAt()).thenReturn(pastDeadline);

        LockAttemptRow lockRow = mock(LockAttemptRow.class);
        when(lockRow.getId()).thenReturn(attemptId);
        when(lockRow.getUserId()).thenReturn(userId);
        when(lockRow.getCategory()).thenReturn("GRAMMAR");
        when(lockRow.getSourceType()).thenReturn("GRAMMAR_TOPIC");
        when(lockRow.getScoringVersion()).thenReturn(2);
        when(lockRow.getTotalCount()).thenReturn(1);
        when(lockRow.getStartedAt()).thenReturn(NOW.minusSeconds(600));
        when(lockRow.getDeadlineAt()).thenReturn(pastDeadline);
        when(lockRow.getStatus()).thenReturn("IN_PROGRESS");

        PublicQuestionRow questionRow = mock(PublicQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Q1\",\"refs\":[],\"materials\":[]}";
                        });

        when(attempts.findHeader(attemptId, userId))
                .thenReturn(Optional.of(overdueHeader))
                .thenReturn(Optional.of(submittedHeader));
        when(attempts.lockAttemptForUpdate(attemptId, userId)).thenReturn(Optional.of(lockRow));
        when(attempts.findPublicGroups(attemptId)).thenReturn(List.of());
        when(attempts.findPublicQuestions(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findPublicOptions(attemptId)).thenReturn(List.of());
        when(attempts.findSavedAnswers(attemptId)).thenReturn(List.of());

        ActiveAttemptResponse response = service.get(userId, attemptId);

        assertThat(txManager.readOnlyFlags).containsExactly(true, false);
        assertThat(txManager.committedCount).isEqualTo(2);
        verify(gradingEngine).grade(any(LockedAttempt.class), eq(SubmitReason.TIME_LIMIT), eq(NOW));
        assertThat(response.status()).isEqualTo("SUBMITTED");
    }

    @Test
    void resultsReleasesReadOnlyTransactionBeforeMappingAndIgnoresMetaAndLegacyBackfill() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        UUID correctOptId = UUID.randomUUID();

        ResultHeaderRow header = mock(ResultHeaderRow.class);
        when(header.getId()).thenReturn(attemptId);
        when(header.getCategory()).thenReturn("GRAMMAR");
        when(header.getSourceType()).thenReturn("GRAMMAR_TOPIC");
        when(header.getSourceTopicId()).thenReturn(UUID.randomUUID());
        when(header.getStatus()).thenReturn("SUBMITTED");
        when(header.getAttemptMode()).thenReturn("PRACTICE");
        when(header.getTotalCount()).thenReturn(1);
        when(header.getCorrectCount()).thenReturn(1);
        when(header.getAnsweredCount()).thenReturn(1);
        when(header.getStartedAt()).thenReturn(NOW.minusSeconds(120));
        when(header.getSubmittedAt()).thenReturn(NOW);
        when(header.getEffectiveFinishedAt()).thenReturn(NOW);
        when(header.getSubmitReason()).thenReturn("MANUAL");
        when(header.getDurationSeconds()).thenReturn(120);

        ResultGroupRow groupRow = mock(ResultGroupRow.class);
        when(groupRow.getId()).thenReturn(UUID.randomUUID());
        when(groupRow.getOrdinal()).thenReturn(1);
        when(groupRow.getPartNumber()).thenReturn(3);
        when(groupRow.getPublicJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"group_type\":\"CONVERSATION\",\"materials\":[]}";
                        });
        when(groupRow.getPrivateJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"materials\":[{\"material_key\":\"transcript\","
                                    + "\"material_type\":\"TRANSCRIPT\",\"position\":1,"
                                    + "\"body\":{\"segments\":[{\"text\":\"Hello\"}]}}]}";
                        });

        ResultQuestionRow questionRow = mock(ResultQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Q1\",\"refs\":[],\"materials\":[],"
                                    + "\"meta\":{\"topic_ids\":[\"secret\"]},\"legacy_backfill\":true}";
                        });
        when(questionRow.getAnswerKeyJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"correct_option_snapshot_id\":\""
                                    + correctOptId
                                    + "\",\"correct_option_ordinal\":1,"
                                    + "\"explanation\":\"Because\",\"evidence\":[]}";
                        });

        ResultOptionRow optionRow = mock(ResultOptionRow.class);
        when(optionRow.getSnapshotId()).thenReturn(questionSnapId);
        when(optionRow.getId()).thenReturn(correctOptId);
        when(optionRow.getLabel()).thenReturn("A");
        when(optionRow.getBody()).thenReturn("Answer");

        ResultAnswerRow answerRow = mock(ResultAnswerRow.class);
        when(answerRow.getSnapshotId()).thenReturn(questionSnapId);
        when(answerRow.getSelectedOptionId()).thenReturn(correctOptId);
        when(answerRow.getIsCorrect()).thenReturn(true);

        when(attempts.findHeaderForResult(attemptId, userId)).thenReturn(Optional.of(header));
        when(attempts.findGroupsForResult(attemptId)).thenReturn(List.of(groupRow));
        when(attempts.findQuestionsForResult(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findOptionsForResult(attemptId)).thenReturn(List.of(optionRow));
        when(attempts.findAnswersForResult(attemptId)).thenReturn(List.of(answerRow));

        AttemptResultResponse response = service.results(userId, attemptId);

        assertThat(txManager.readOnlyFlags).containsExactly(true);
        assertThat(txManager.committedCount).isEqualTo(1);
        assertThat(txManager.inTransaction.get()).isFalse();
        assertThat(
                        response.groups()
                                .getFirst()
                                .reviewMaterials()
                                .getFirst()
                                .body()
                                .path("segments")
                                .get(0)
                                .path("text")
                                .asString())
                .isEqualTo("Hello");
        assertThat(gradingEngine).isNotNull();
        String serialized = JsonMapper.builder().build().writeValueAsString(response);
        assertThat(serialized).doesNotContain("legacy_backfill").doesNotContain("secret");
    }

    @Test
    void resultsOverdueGradesInWriteTxAndReleasesBeforeMapping() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        UUID correctOptId = UUID.randomUUID();
        Instant pastDeadline = NOW.minusSeconds(30);

        ResultHeaderRow overdueHeader = mock(ResultHeaderRow.class);
        when(overdueHeader.getStatus()).thenReturn("IN_PROGRESS");
        when(overdueHeader.getDeadlineAt()).thenReturn(pastDeadline);

        ResultHeaderRow submittedHeader = mock(ResultHeaderRow.class);
        when(submittedHeader.getId()).thenReturn(attemptId);
        when(submittedHeader.getCategory()).thenReturn("GRAMMAR");
        when(submittedHeader.getSourceType()).thenReturn("GRAMMAR_TOPIC");
        when(submittedHeader.getSourceTopicId()).thenReturn(UUID.randomUUID());
        when(submittedHeader.getStatus()).thenReturn("SUBMITTED");
        when(submittedHeader.getAttemptMode()).thenReturn("PRACTICE");
        when(submittedHeader.getTotalCount()).thenReturn(1);
        when(submittedHeader.getCorrectCount()).thenReturn(0);
        when(submittedHeader.getAnsweredCount()).thenReturn(0);
        when(submittedHeader.getStartedAt()).thenReturn(NOW.minusSeconds(600));
        when(submittedHeader.getSubmittedAt()).thenReturn(NOW);
        when(submittedHeader.getEffectiveFinishedAt()).thenReturn(pastDeadline);
        when(submittedHeader.getSubmitReason()).thenReturn("TIME_LIMIT");
        when(submittedHeader.getDurationSeconds()).thenReturn(570);

        LockAttemptRow lockRow = mock(LockAttemptRow.class);
        when(lockRow.getId()).thenReturn(attemptId);
        when(lockRow.getUserId()).thenReturn(userId);
        when(lockRow.getCategory()).thenReturn("GRAMMAR");
        when(lockRow.getSourceType()).thenReturn("GRAMMAR_TOPIC");
        when(lockRow.getScoringVersion()).thenReturn(2);
        when(lockRow.getTotalCount()).thenReturn(1);
        when(lockRow.getStartedAt()).thenReturn(NOW.minusSeconds(600));
        when(lockRow.getDeadlineAt()).thenReturn(pastDeadline);
        when(lockRow.getStatus()).thenReturn("IN_PROGRESS");

        ResultQuestionRow questionRow = mock(ResultQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Q1\",\"refs\":[],\"materials\":[]}";
                        });
        when(questionRow.getAnswerKeyJson())
                .thenReturn(
                        "{\"correct_option_snapshot_id\":\""
                                + correctOptId
                                + "\",\"correct_option_ordinal\":1,"
                                + "\"explanation\":\"Because\",\"evidence\":[]}");

        when(attempts.findHeaderForResult(attemptId, userId))
                .thenReturn(Optional.of(overdueHeader))
                .thenReturn(Optional.of(submittedHeader));
        when(attempts.lockAttemptForUpdate(attemptId, userId)).thenReturn(Optional.of(lockRow));
        when(attempts.findGroupsForResult(attemptId)).thenReturn(List.of());
        when(attempts.findQuestionsForResult(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findOptionsForResult(attemptId)).thenReturn(List.of());
        when(attempts.findAnswersForResult(attemptId)).thenReturn(List.of());

        AttemptResultResponse response = service.results(userId, attemptId);

        assertThat(txManager.readOnlyFlags).containsExactly(true, false);
        assertThat(txManager.committedCount).isEqualTo(2);
        verify(gradingEngine).grade(any(LockedAttempt.class), eq(SubmitReason.TIME_LIMIT), eq(NOW));
        assertThat(response.status()).isEqualTo("SUBMITTED");
    }

    @Test
    void startReplayReleasesTransactionBeforeMapping() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID setId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        StartAttemptRequest request =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", setId, null, null), null, "PRACTICE");
        String requestHash = RequestHasher.hash(request);

        ReplayRow replayRow = mock(ReplayRow.class);
        when(replayRow.getId()).thenReturn(attemptId);
        when(replayRow.getRequestHash()).thenReturn(requestHash);

        AttemptHeaderRow header = mock(AttemptHeaderRow.class);
        when(header.getId()).thenReturn(attemptId);
        when(header.getCategory()).thenReturn("TOEIC");
        when(header.getSourceType()).thenReturn("PRACTICE_SET");
        when(header.getSourceSetId()).thenReturn(setId);
        when(header.getStatus()).thenReturn("IN_PROGRESS");
        when(header.getAttemptMode()).thenReturn("PRACTICE");
        when(header.getTotalCount()).thenReturn(1);
        when(header.getStartedAt()).thenReturn(NOW);
        when(header.getLastActiveAt()).thenReturn(NOW);
        when(header.getTopicIds()).thenReturn(new UUID[0]);

        PublicQuestionRow questionRow = mock(PublicQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Replayed prompt\",\"refs\":[],\"materials\":[]}";
                        });

        when(attempts.findReplayRow(userId, requestId)).thenReturn(Optional.of(replayRow));
        when(attempts.findHeader(attemptId, userId)).thenReturn(Optional.of(header));
        when(attempts.findPublicGroups(attemptId)).thenReturn(List.of());
        when(attempts.findPublicQuestions(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findPublicOptions(attemptId)).thenReturn(List.of());
        when(attempts.findSavedAnswers(attemptId)).thenReturn(List.of());

        StartResult result = service.start(userId, requestId.toString(), request);

        assertThat(result.created()).isFalse();
        assertThat(result.attempt().id()).isEqualTo(attemptId);
        assertThat(result.attempt().questions().getFirst().prompt()).isEqualTo("Replayed prompt");
        assertThat(txManager.committedCount).isEqualTo(1);
        assertThat(txManager.inTransaction.get()).isFalse();
    }

    @Test
    void startAttemptsC2ConflictReplayReleasesTransactionBeforeMapping() {
        AttemptRepository attempts = mock(AttemptRepository.class);
        AttemptGradingEngine gradingEngine = mock(AttemptGradingEngine.class);
        TrackingTxManager txManager = new TrackingTxManager();
        AttemptServiceImpl service = newService(attempts, gradingEngine, txManager);

        UUID userId = UUID.randomUUID();
        UUID setId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID questionSnapId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        StartAttemptRequest request =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", setId, null, null), null, "PRACTICE");
        String requestHash = RequestHasher.hash(request);

        ReplayRow replayRow = mock(ReplayRow.class);
        when(replayRow.getId()).thenReturn(attemptId);
        when(replayRow.getRequestHash()).thenReturn(requestHash);

        AttemptHeaderRow header = mock(AttemptHeaderRow.class);
        when(header.getId()).thenReturn(attemptId);
        when(header.getCategory()).thenReturn("TOEIC");
        when(header.getSourceType()).thenReturn("PRACTICE_SET");
        when(header.getSourceSetId()).thenReturn(setId);
        when(header.getStatus()).thenReturn("IN_PROGRESS");
        when(header.getAttemptMode()).thenReturn("PRACTICE");
        when(header.getTotalCount()).thenReturn(1);
        when(header.getStartedAt()).thenReturn(NOW);
        when(header.getLastActiveAt()).thenReturn(NOW);
        when(header.getTopicIds()).thenReturn(new UUID[0]);

        PublicQuestionRow questionRow = mock(PublicQuestionRow.class);
        when(questionRow.getId()).thenReturn(questionSnapId);
        when(questionRow.getPosition()).thenReturn(1);
        when(questionRow.getDisplayNumber()).thenReturn(1);
        when(questionRow.getQuestionJson())
                .thenAnswer(
                        inv -> {
                            assertThat(txManager.inTransaction.get()).isFalse();
                            return "{\"question_kind\":\"STANDARD\",\"option_display\":\"TEXT\","
                                    + "\"prompt\":\"Conflict replay\",\"refs\":[],\"materials\":[]}";
                        });

        var c2Violation =
                new DataIntegrityViolationException(
                        "unique violation",
                        new ConstraintViolationException(
                                "insert failed",
                                new SQLException(
                                        "duplicate key value violates unique constraint \"attempts_c2\""),
                                "attempts_c2"));
        when(attempts.findReplayRow(userId, requestId))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(replayRow));
        when(attempts.lockOpenAttempts(userId)).thenThrow(c2Violation);
        when(attempts.findHeader(attemptId, userId)).thenReturn(Optional.of(header));
        when(attempts.findPublicGroups(attemptId)).thenReturn(List.of());
        when(attempts.findPublicQuestions(attemptId)).thenReturn(List.of(questionRow));
        when(attempts.findPublicOptions(attemptId)).thenReturn(List.of());
        when(attempts.findSavedAnswers(attemptId)).thenReturn(List.of());

        StartResult result = service.start(userId, requestId.toString(), request);

        assertThat(result.created()).isFalse();
        assertThat(result.attempt().id()).isEqualTo(attemptId);
        assertThat(result.attempt().questions().getFirst().prompt()).isEqualTo("Conflict replay");
        assertThat(txManager.committedCount).isEqualTo(1);
        assertThat(txManager.inTransaction.get()).isFalse();
    }

    @Test
    void staleSealRetryChargesStartLimitOnce() {
        PracticeEvents practiceEvents = mock(PracticeEvents.class);
        when(practiceEvents.prepareSeal(any(), any()))
                .thenThrow(
                        new com.masterenglish.api.common.error.StaleSealSelectionException(
                                "sealed sources changed"));
        AttemptRateLimitStore store = mock(AttemptRateLimitStore.class);
        AttemptServiceImpl service =
                newServiceWithStore(
                        mock(AttemptRepository.class),
                        mock(AttemptGradingEngine.class),
                        new TrackingTxManager(),
                        practiceEvents,
                        store);
        UUID userId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        StartAttemptRequest request =
                new StartAttemptRequest(
                        new SourceRequest("GRAMMAR_TOPIC", null, UUID.randomUUID(), null), 5, null);

        assertThatThrownBy(() -> service.start(userId, requestId.toString(), request))
                .isInstanceOf(BusinessException.class);

        verify(store, times(1)).checkAndRecord(eq("start_min"), eq(userId), any(), any(), anyInt());
        verify(store, times(1))
                .checkAndRecord(eq("start_hour"), eq(userId), any(), any(), anyInt());
    }

    private static AttemptServiceImpl newServiceWithStore(
            AttemptRepository attempts,
            AttemptGradingEngine gradingEngine,
            PlatformTransactionManager txManager,
            PracticeEvents practiceEvents,
            AttemptRateLimitStore store) {
        ObjectProvider<AttemptRateLimitStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new AttemptServiceImpl(
                mock(IdentityEvents.class),
                practiceEvents,
                mock(ContentEvents.class),
                attempts,
                gradingEngine,
                txManager,
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new ResultsQueryWindow(
                        mock(com.masterenglish.api.common.events.NotificationEvents.class),
                        Clock.fixed(NOW, ZoneOffset.UTC)),
                mock(com.masterenglish.api.common.events.LearningEvents.class),
                provider);
    }

    private static AttemptServiceImpl newService(
            AttemptRepository attempts,
            AttemptGradingEngine gradingEngine,
            PlatformTransactionManager txManager) {
        return new AttemptServiceImpl(
                mock(IdentityEvents.class),
                mock(PracticeEvents.class),
                mock(ContentEvents.class),
                attempts,
                gradingEngine,
                txManager,
                JsonMapper.builder().build(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                new ResultsQueryWindow(
                        mock(com.masterenglish.api.common.events.NotificationEvents.class),
                        Clock.fixed(NOW, ZoneOffset.UTC)),
                mock(com.masterenglish.api.common.events.LearningEvents.class),
                null);
    }

    private static final class TrackingTxManager implements PlatformTransactionManager {
        final AtomicBoolean inTransaction = new AtomicBoolean(false);
        final List<Boolean> readOnlyFlags = new ArrayList<>();
        int committedCount = 0;

        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            assertThat(inTransaction.compareAndSet(false, true)).isTrue();
            readOnlyFlags.add(definition != null && definition.isReadOnly());
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            assertThat(inTransaction.compareAndSet(true, false)).isTrue();
            committedCount++;
        }

        @Override
        public void rollback(TransactionStatus status) {
            inTransaction.set(false);
        }
    }
}
