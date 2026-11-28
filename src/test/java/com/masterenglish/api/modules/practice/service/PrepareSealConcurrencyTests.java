package com.masterenglish.api.modules.practice.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PrepareSealConcurrencyTests {

    static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    static final UUID Q06 = UUID.fromString("e5000000-0010-4000-8000-000000000006");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PracticeEvents practiceEvents;
    @Autowired private TransactionTemplate txTemplate;

    @BeforeEach
    void seed() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @Test
    void publishWaitsForOpenSeal() throws Exception {
        CountDownLatch sealAcquired = new CountDownLatch(1);
        CountDownLatch releaseSeal = new CountDownLatch(1);
        AtomicBoolean updateFinished = new AtomicBoolean(false);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SealSource> threadA =
                    pool.submit(
                            () ->
                                    txTemplate.execute(
                                            status -> {
                                                SealSource src =
                                                        practiceEvents.prepareSeal(
                                                                UUID.randomUUID(),
                                                                new PracticeSetSeal(S01));
                                                sealAcquired.countDown();
                                                try {
                                                    assertThat(
                                                                    releaseSeal.await(
                                                                            10, TimeUnit.SECONDS))
                                                            .isTrue();
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                    throw new RuntimeException(e);
                                                }
                                                return src;
                                            }));

            assertThat(sealAcquired.await(10, TimeUnit.SECONDS)).isTrue();

            Future<Integer> threadB =
                    pool.submit(
                            () ->
                                    txTemplate.execute(
                                            status -> {
                                                int updated =
                                                        jdbc.update(
                                                                "UPDATE questions SET updated_at = now() WHERE id = ?",
                                                                Q06);
                                                updateFinished.set(true);
                                                return updated;
                                            }));

            // Wait 500ms: Thread B must still be blocked by FOR SHARE lock held by Thread A
            Thread.sleep(500);
            assertThat(updateFinished.get()).isFalse();
            assertThat(threadB.isDone()).isFalse();

            // Release Thread A -> commits -> Thread B finishes
            releaseSeal.countDown();
            assertThat(threadA.get(10, TimeUnit.SECONDS).questions()).hasSize(24);
            assertThat(threadB.get(10, TimeUnit.SECONDS)).isEqualTo(1);
            assertThat(updateFinished.get()).isTrue();
        } finally {
            releaseSeal.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void twoSealsShareLocks() throws Exception {
        CountDownLatch bothAcquired = new CountDownLatch(2);
        CountDownLatch releaseBoth = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<SealSource> f1 =
                    pool.submit(
                            () ->
                                    txTemplate.execute(
                                            status -> {
                                                SealSource src =
                                                        practiceEvents.prepareSeal(
                                                                UUID.randomUUID(),
                                                                new PracticeSetSeal(S01));
                                                bothAcquired.countDown();
                                                try {
                                                    releaseBoth.await(10, TimeUnit.SECONDS);
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                }
                                                return src;
                                            }));
            Future<SealSource> f2 =
                    pool.submit(
                            () ->
                                    txTemplate.execute(
                                            status -> {
                                                SealSource src =
                                                        practiceEvents.prepareSeal(
                                                                UUID.randomUUID(),
                                                                new PracticeSetSeal(S01));
                                                bothAcquired.countDown();
                                                try {
                                                    releaseBoth.await(10, TimeUnit.SECONDS);
                                                } catch (InterruptedException e) {
                                                    Thread.currentThread().interrupt();
                                                }
                                                return src;
                                            }));

            assertThat(bothAcquired.await(10, TimeUnit.SECONDS)).isTrue();
            releaseBoth.countDown();

            assertThat(f1.get(10, TimeUnit.SECONDS).questions()).hasSize(24);
            assertThat(f2.get(10, TimeUnit.SECONDS).questions()).hasSize(24);
        } finally {
            releaseBoth.countDown();
            pool.shutdownNow();
        }
    }
}
