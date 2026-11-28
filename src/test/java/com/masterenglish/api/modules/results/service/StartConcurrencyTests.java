package com.masterenglish.api.modules.results.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class StartConcurrencyTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private AttemptService attempts;

    private UUID userId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        User user =
                new User(
                        "concurrent-"
                                + UUID.randomUUID().toString().substring(0, 8)
                                + "@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Concurrent",
                        "Learner");
        user.addRole(learnerRole);
        user.markEmailVerified(Instant.now());
        userId = userRepository.saveAndFlush(user).getId();
    }

    @Test
    void sameKeyParallelCreatesOne() throws Exception {
        String key = UUID.randomUUID().toString();
        StartAttemptRequest req =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", S01, null, null), null, "PRACTICE");

        int workers = 4;
        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        try {
            List<Callable<StartResult>> tasks = new ArrayList<>();
            for (int i = 0; i < workers; i++) {
                tasks.add(
                        () -> {
                            gate.await();
                            return attempts.start(userId, key, req);
                        });
            }
            List<Future<StartResult>> futures = new ArrayList<>();
            for (Callable<StartResult> t : tasks) {
                futures.add(pool.submit(t));
            }
            gate.countDown();

            List<StartResult> results = new ArrayList<>();
            for (Future<StartResult> f : futures) {
                results.add(f.get());
            }

            assertThat(results).filteredOn(StartResult::created).hasSize(1);
            assertThat(results).filteredOn(r -> !r.created()).hasSize(workers - 1);
            assertThat(results.stream().map(r -> r.attempt().id()).distinct()).hasSize(1);
            Integer count =
                    jdbc.queryForObject(
                            "SELECT count(*) FROM attempts WHERE user_id = ?",
                            Integer.class,
                            userId);
            assertThat(count).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void fifthAndSixthParallel() throws Exception {
        StartAttemptRequest req =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", S01, null, null), null, "PRACTICE");
        for (int i = 0; i < 4; i++) {
            assertThat(attempts.start(userId, UUID.randomUUID().toString(), req).created())
                    .isTrue();
        }

        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> f1 =
                    pool.submit(
                            () -> {
                                gate.await();
                                try {
                                    return attempts.start(
                                            userId, UUID.randomUUID().toString(), req);
                                } catch (BusinessException ex) {
                                    return ex;
                                }
                            });
            Future<Object> f2 =
                    pool.submit(
                            () -> {
                                gate.await();
                                try {
                                    return attempts.start(
                                            userId, UUID.randomUUID().toString(), req);
                                } catch (BusinessException ex) {
                                    return ex;
                                }
                            });
            gate.countDown();

            List<Object> outcomes = List.of(f1.get(), f2.get());
            List<StartResult> successes =
                    outcomes.stream()
                            .filter(StartResult.class::isInstance)
                            .map(StartResult.class::cast)
                            .toList();
            List<BusinessException> rejections =
                    outcomes.stream()
                            .filter(BusinessException.class::isInstance)
                            .map(BusinessException.class::cast)
                            .toList();

            assertThat(successes).hasSize(1);
            assertThat(rejections).hasSize(1);
            assertThat(rejections.getFirst().getErrorCode())
                    .isEqualTo(ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED);

            Integer openCount =
                    jdbc.queryForObject(
                            "SELECT count(*) FROM attempts WHERE user_id = ? AND status = 'IN_PROGRESS'",
                            Integer.class,
                            userId);
            assertThat(openCount).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }
    }
}
