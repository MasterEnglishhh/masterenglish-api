package com.masterenglish.api.modules.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.service.AttemptService;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.context.WebApplicationContext;

/** T5 §11.4, with the production-sized JDBC pool. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=5")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MistakeRecordConcurrencyTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;
    @MockitoSpyBean private MistakeRecordRepository mistakes;

    @Autowired
    private com.masterenglish.api.modules.learning.service.impl.MistakeProjectionService projection;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @AfterEach
    void waitForEventPublications() {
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
    void twoAttemptsSameUserOverlap() throws Exception {
        UUID userId = createUser().getId();
        UUID first = start(userId);
        UUID second = start(userId);
        // The seed has fewer than the 50 questions in the brief, so every seeded question is
        // shared.
        List<UUID> shared =
                jdbc.queryForList(
                        "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id=? ORDER BY question_id",
                        UUID.class,
                        first);
        attempts.submit(userId, first);
        attempts.submit(userId, second);
        await().atMost(Duration.ofSeconds(15))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM mistake_processed_attempts WHERE user_id=?",
                                                Integer.class,
                                                userId)
                                        == 2);
        UUID[] ascending = shared.toArray(UUID[]::new);
        UUID[] descending = shared.reversed().toArray(UUID[]::new);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 20; round++) {
                jdbc.update("DELETE FROM mistake_records WHERE user_id = ?", userId);
                jdbc.update("DELETE FROM mistake_processed_attempts WHERE user_id = ?", userId);
                CyclicBarrier barrier = new CyclicBarrier(2);
                List<Future<Integer>> futures =
                        pool.invokeAll(
                                List.of(
                                        apply(barrier, first, userId, ascending),
                                        apply(barrier, second, userId, descending)));
                for (Future<Integer> future : futures) {
                    assertThat(future.get()).isEqualTo(shared.size());
                }
                assertThat(
                                jdbc.queryForList(
                                        "SELECT wrong_count FROM mistake_records WHERE user_id = ?",
                                        Integer.class,
                                        userId))
                        .hasSize(shared.size())
                        .containsOnly(2);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void listenersNeverExceedTwoConcurrent() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        doAnswer(
                        invocation -> {
                            peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                            try {
                                Thread.sleep(50);
                                return mockingDetails(invocation.getMock())
                                        .getMockCreationSettings()
                                        .getDefaultAnswer()
                                        .answer(invocation);
                            } finally {
                                running.decrementAndGet();
                            }
                        })
                .when(mistakes)
                .claim(any(), any(), any());
        record Open(UUID userId, UUID attemptId) {}
        List<Open> open = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            UUID userId = createUser().getId();
            open.add(new Open(userId, start(userId)));
        }
        UserPrincipal reader = createUser();
        MockMvc mockMvc =
                MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        open.forEach(item -> attempts.submit(item.userId(), item.attemptId()));
        ExecutorService pool = Executors.newFixedThreadPool(10);
        try {
            List<Callable<Integer>> reads = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                reads.add(
                        () ->
                                mockMvc.perform(
                                                get("/api/v1/practice-sets")
                                                        .param("category", "TOEIC")
                                                        .with(user(reader)))
                                        .andReturn()
                                        .getResponse()
                                        .getStatus());
            }
            for (Future<Integer> read : pool.invokeAll(reads, 30, TimeUnit.SECONDS)) {
                assertThat(read.get()).isEqualTo(200);
            }
        } finally {
            pool.shutdownNow();
        }

        String attemptIdsJson =
                "[\""
                        + open.stream()
                                .map(item -> item.attemptId().toString())
                                .collect(Collectors.joining("\",\""))
                        + "\"]";
        await().atMost(Duration.ofSeconds(30))
                .until(
                        () ->
                                jdbc.queryForObject(
                                                "SELECT count(*) FROM event_publication WHERE"
                                                        + " status = 'COMPLETED' AND EXISTS ("
                                                        + " SELECT 1 FROM jsonb_array_elements_text(?::jsonb)"
                                                        + " AS id(value) WHERE serialized_event LIKE"
                                                        + " '%' || id.value || '%')",
                                                Integer.class, attemptIdsJson)
                                        == 30);
        assertThat(peak.get()).isBetween(1, 2);
    }

    private Callable<Integer> apply(
            CyclicBarrier barrier, UUID attemptId, UUID userId, UUID[] wrong) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            return projection.apply(
                    new com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted(
                            UUID.randomUUID(),
                            attemptId,
                            userId,
                            "TOEIC",
                            "PRACTICE_SET",
                            "MANUAL",
                            Instant.now(),
                            Instant.now(),
                            java.util.Arrays.stream(wrong)
                                    .map(
                                            q ->
                                                    new com.masterenglish.api.common.events
                                                            .ResultsEvents.QuestionOutcome(
                                                            q, 5, false, true))
                                    .toList()));
        };
    }

    private UUID start(UUID userId) {
        return attempts.start(
                        userId,
                        UUID.randomUUID().toString(),
                        new StartAttemptRequest(
                                new SourceRequest("PRACTICE_SET", S01, null, null),
                                null,
                                "PRACTICE"))
                .attempt()
                .id();
    }

    private UserPrincipal createUser() {
        User u = new User("mrc-" + UUID.randomUUID() + "@example.com", "x", "Mistake", "Race");
        u.addRole(entityManager.find(Role.class, (short) 1));
        u.markEmailVerified(Instant.now());
        return UserPrincipal.create(userRepository.saveAndFlush(u));
    }
}
