package com.masterenglish.api.infrastructure.persistence;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import jakarta.persistence.EntityManager;
import java.util.Objects;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Coordinates scheduled background jobs across multiple API replicas using PostgreSQL
 * transaction-scoped advisory locks ({@code pg_try_advisory_xact_lock}).
 */
@Slf4j
@Component
public class PostgresAdvisoryJobLock implements DistributedJobLock {

    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    public PostgresAdvisoryJobLock(
            EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager =
                Objects.requireNonNull(entityManager, "entityManager must not be null");
        this.transactionTemplate =
                new TransactionTemplate(
                        Objects.requireNonNull(
                                transactionManager, "transactionManager must not be null"));
    }

    @Override
    public boolean runIfAcquired(String lockName, Runnable task) {
        Objects.requireNonNull(lockName, "lockName must not be null");
        Objects.requireNonNull(task, "task must not be null");

        return Boolean.TRUE.equals(
                transactionTemplate.execute(
                        status -> {
                            Object result =
                                    entityManager
                                            .createNativeQuery(
                                                    "SELECT pg_try_advisory_xact_lock(hashtextextended(CAST(:lockName AS text), 0))")
                                            .setParameter("lockName", lockName)
                                            .getSingleResult();
                            boolean acquired = Boolean.TRUE.equals(result);
                            if (!acquired) {
                                log.debug(
                                        "Skipped scheduled job '{}' because another replica holds the lock",
                                        lockName);
                                return false;
                            }
                            task.run();
                            return true;
                        }));
    }
}
