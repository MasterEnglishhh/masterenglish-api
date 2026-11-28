package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.reset;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.StartResult;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Regression tests for I1: unlocked backfill + single canonical lock phase + stale retries. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BackfillLockOrderConcurrencyTests {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;
    @Autowired private PlatformTransactionManager txManager;
    @MockitoSpyBean private QuestionRepository questionRepository;

    @BeforeEach
    void resetSpy() {
        reset(questionRepository);
    }

    @AfterEach
    void waitForEventPublications() {
        reset(questionRepository);
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " completion_date IS NULL AND status <>"
                                                        + " 'FAILED'",
                                                Integer.class)
                                        == 0);
    }

    @Test
    void unlockedBackfillThenCanonicalLockPreventsDeadlock() throws Exception {
        UUID userId = createLearner();
        UUID topicId = insertTopic(userId);
        UUID qLow = insertQuestion(userId, topicId, 2);
        UUID qMid = insertQuestion(userId, topicId, 2);
        UUID qBadHigh = insertQuestion(userId, topicId, 1); // fails V-14 (< 2 options)

        // Sort order guarantees qLow < qMid UUID strings so canonical lock always locks qLow first.
        if (qLow.toString().compareTo(qMid.toString()) > 0) {
            UUID tmp = qLow;
            qLow = qMid;
            qMid = tmp;
        }
        final UUID lowId = qLow;
        final UUID midId = qMid;

        // Find requestId where Round 0 selects [qBadHigh, qMid] -> rejects qBadHigh -> Round 1 adds
        // qLow.
        UUID reqId = findRequestIdOrdering(qBadHigh, midId, lowId);

        CountDownLatch round0LoadedUnlocked = new CountDownLatch(1);
        CountDownLatch threadBHeldLow = new CountDownLatch(1);
        AtomicInteger candidateCalls = new AtomicInteger();

        doAnswer(
                        inv -> {
                            Object result =
                                    mockingDetails(questionRepository)
                                            .getMockCreationSettings()
                                            .getDefaultAnswer()
                                            .answer(inv);
                            if (candidateCalls.incrementAndGet() == 1) {
                                round0LoadedUnlocked.countDown();
                                assertThat(threadBHeldLow.await(10, TimeUnit.SECONDS)).isTrue();
                            }
                            return result;
                        })
                .when(questionRepository)
                .findCandidateSealQuestions(any(), any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<StartResult> threadA =
                    pool.submit(
                            () ->
                                    attempts.start(
                                            userId,
                                            reqId.toString(),
                                            new StartAttemptRequest(
                                                    new SourceRequest(
                                                            "GRAMMAR_TOPIC", null, topicId, null),
                                                    2,
                                                    "PRACTICE")));
            Future<Void> threadB =
                    pool.submit(
                            () -> {
                                assertThat(round0LoadedUnlocked.await(10, TimeUnit.SECONDS))
                                        .isTrue();
                                new TransactionTemplate(txManager)
                                        .executeWithoutResult(
                                                status -> {
                                                    jdbc.queryForList(
                                                            "SELECT id FROM questions WHERE id = ? FOR UPDATE",
                                                            UUID.class,
                                                            lowId);
                                                    threadBHeldLow.countDown();
                                                    // Wait long enough for Thread A to finish Round
                                                    // 1
                                                    // (unlocked) and wait for qLow in Phase 2.
                                                    // Because
                                                    // Phase 1 never locked qMid, Thread B acquires
                                                    // qMid
                                                    // without any 40P01 cycle.
                                                    try {
                                                        Thread.sleep(150);
                                                    } catch (InterruptedException e) {
                                                        Thread.currentThread().interrupt();
                                                    }
                                                    jdbc.queryForList(
                                                            "SELECT id FROM questions WHERE id = ? FOR UPDATE",
                                                            UUID.class,
                                                            midId);
                                                });
                                return null;
                            });

            threadB.get(15, TimeUnit.SECONDS);
            StartResult started = threadA.get(15, TimeUnit.SECONDS);
            assertThat(started.created()).isTrue();
            assertThat(started.attempt().totalCount()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void staleSelectionBetweenPhase1AndPhase2RetriesAndRecovers() {
        UUID userId = createLearner();
        UUID topicId = insertTopic(userId);
        UUID q1 = insertQuestion(userId, topicId, 2);
        UUID q2 = insertQuestion(userId, topicId, 2);
        UUID reqId = findRequestIdOrdering(q1, q2);

        AtomicInteger lockCalls = new AtomicInteger();
        doAnswer(
                        inv -> {
                            if (lockCalls.incrementAndGet() == 1) {
                                // Simulate concurrent corruption committed in another tx before
                                // Phase
                                // 2 lock
                                TransactionTemplate separateTx = new TransactionTemplate(txManager);
                                separateTx.setPropagationBehavior(
                                        TransactionTemplate.PROPAGATION_REQUIRES_NEW);
                                separateTx.executeWithoutResult(
                                        s ->
                                                jdbc.update(
                                                        "DELETE FROM question_options WHERE"
                                                                + " question_id = ? AND position = 2",
                                                        q1));
                            }
                            return mockingDetails(questionRepository)
                                    .getMockCreationSettings()
                                    .getDefaultAnswer()
                                    .answer(inv);
                        })
                .when(questionRepository)
                .findSealQuestions(any(), any());

        StartResult started =
                attempts.start(
                        userId,
                        reqId.toString(),
                        new StartAttemptRequest(
                                new SourceRequest("GRAMMAR_TOPIC", null, topicId, null),
                                1,
                                "PRACTICE"));

        assertThat(started.created()).isTrue();
        assertThat(lockCalls.get()).isEqualTo(2);
        List<UUID> sealedQ =
                jdbc.queryForList(
                        "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id = ?",
                        UUID.class,
                        started.attempt().id());
        assertThat(sealedQ).containsExactly(q2);
    }

    @Test
    void staleSelectionExhaustingRetriesReturnsConflict409() {
        UUID userId = createLearner();
        UUID topicId = insertTopic(userId);
        for (int i = 0; i < 4; i++) {
            insertQuestion(userId, topicId, 2);
        }
        UUID reqId = UUID.randomUUID();

        AtomicInteger lockCalls = new AtomicInteger();
        doAnswer(
                        inv -> {
                            lockCalls.incrementAndGet();
                            @SuppressWarnings("unchecked")
                            var qIds = (java.util.Collection<UUID>) inv.getArgument(0);
                            TransactionTemplate separateTx = new TransactionTemplate(txManager);
                            separateTx.setPropagationBehavior(
                                    TransactionTemplate.PROPAGATION_REQUIRES_NEW);
                            separateTx.executeWithoutResult(
                                    s -> {
                                        for (UUID qId : qIds) {
                                            jdbc.update(
                                                    "DELETE FROM question_options WHERE"
                                                            + " question_id = ? AND position = 2",
                                                    qId);
                                        }
                                    });
                            return mockingDetails(questionRepository)
                                    .getMockCreationSettings()
                                    .getDefaultAnswer()
                                    .answer(inv);
                        })
                .when(questionRepository)
                .findSealQuestions(any(), any());

        assertThatThrownBy(
                        () ->
                                attempts.start(
                                        userId,
                                        reqId.toString(),
                                        new StartAttemptRequest(
                                                new SourceRequest(
                                                        "GRAMMAR_TOPIC", null, topicId, null),
                                                1,
                                                "PRACTICE")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(lockCalls.get()).isEqualTo(3);
    }

    private static UUID findRequestIdOrdering(UUID... ids) {
        for (int i = 0; i < 10_000; i++) {
            UUID candidate = UUID.randomUUID();
            boolean ordered = true;
            for (int j = 0; j + 1 < ids.length; j++) {
                String k1 = SelectionPlanner.orderKey(candidate, ids[j]);
                String k2 = SelectionPlanner.orderKey(candidate, ids[j + 1]);
                if (k1.compareTo(k2) >= 0) {
                    ordered = false;
                    break;
                }
            }
            if (ordered) {
                return candidate;
            }
        }
        throw new IllegalStateException("Could not find ordering requestId");
    }

    private UUID createLearner() {
        UUID userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status,"
                        + " email_verified_at) VALUES (?, ?, 'x', 'Lock', 'Test', 'ACTIVE', NOW())",
                userId,
                "lock-" + userId + "@example.com");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", userId);
        return userId;
    }

    private UUID insertTopic(UUID authorId) {
        UUID topicId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'GRAMMAR_TOPIC', ?)",
                topicId,
                authorId);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version,"
                        + " snapshot, status, created_by, reviewed_by, reviewed_at, published_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'PUBLISHED', ?, ?, NOW(), NOW())",
                revId,
                topicId,
                authorId,
                authorId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?", revId, topicId);
        jdbc.update(
                "INSERT INTO grammar_topics (id, published_revision_id, slug, name, difficulty,"
                        + " sort_order) VALUES (?, ?, ?, 'Concurrency topic', 'BASIC', 1)",
                topicId,
                revId,
                "conc-" + topicId.toString().substring(0, 8));
        return topicId;
    }

    private UUID insertQuestion(UUID authorId, UUID topicId, int optionCount) {
        UUID qId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'QUESTION', ?)",
                qId,
                authorId);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version,"
                        + " snapshot, status, created_by, reviewed_by, reviewed_at, published_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'PUBLISHED', ?, ?, NOW(), NOW())",
                revId,
                qId,
                authorId,
                authorId);
        jdbc.update("UPDATE content_items SET published_revision_id = ? WHERE id = ?", revId, qId);
        jdbc.update(
                "INSERT INTO questions (id, published_revision_id, category, prompt, explanation)"
                        + " VALUES (?, ?, 'GRAMMAR', ?, 'Because.')",
                qId,
                revId,
                "Prompt for " + qId);
        jdbc.update(
                "INSERT INTO question_topics (question_id, topic_id) VALUES (?, ?)", qId, topicId);
        for (int i = 1; i <= optionCount; i++) {
            jdbc.update(
                    "INSERT INTO question_options (id, question_id, position, body, is_correct)"
                            + " VALUES (?, ?, ?, ?, ?)",
                    UUID.randomUUID(),
                    qId,
                    i,
                    "Opt " + i,
                    i == 1);
        }
        return qId;
    }
}
