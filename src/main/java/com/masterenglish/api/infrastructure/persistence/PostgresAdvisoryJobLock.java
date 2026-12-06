package com.masterenglish.api.infrastructure.persistence;

import com.masterenglish.api.common.scheduling.DistributedJobLock;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import javax.sql.DataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Coordinates scheduled background jobs across multiple API replicas using PostgreSQL
 * session-scoped advisory locks ({@code pg_try_advisory_lock}) on a dedicated JDBC connection so
 * inner batch transactions can commit independently without holding locks across external I/O.
 */
@Slf4j
@Component
public class PostgresAdvisoryJobLock implements DistributedJobLock {

    private static final String TRY_LOCK_SQL =
            "SELECT pg_try_advisory_lock(hashtextextended(CAST(? AS text), 0))";
    private static final String UNLOCK_SQL =
            "SELECT pg_advisory_unlock(hashtextextended(CAST(? AS text), 0))";

    private final DataSource dataSource;

    public PostgresAdvisoryJobLock(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource must not be null");
    }

    @Override
    public boolean runIfAcquired(String lockName, Runnable task) {
        Objects.requireNonNull(lockName, "lockName must not be null");
        Objects.requireNonNull(task, "task must not be null");

        try (Connection connection = dataSource.getConnection()) {
            boolean acquired = tryLock(connection, lockName);
            if (!acquired) {
                log.debug(
                        "Skipped scheduled job '{}' because another replica holds the lock",
                        lockName);
                return false;
            }
            try {
                task.run();
                return true;
            } finally {
                unlockQuietly(connection, lockName);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(
                    "Failed to coordinate advisory lock for job '" + lockName + "'", e);
        }
    }

    private static boolean tryLock(Connection connection, String lockName) throws SQLException {
        try (PreparedStatement stmt = connection.prepareStatement(TRY_LOCK_SQL)) {
            stmt.setString(1, lockName);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    /** A session lock outlives the borrow, so drop the physical connection if unlock failed. */
    private static void abortQuietly(Connection connection) {
        try {
            connection.abort(Runnable::run);
        } catch (SQLException e) {
            log.warn(
                    "Failed to abort connection after advisory unlock failure: {}", e.getMessage());
        }
    }

    private static void unlockQuietly(Connection connection, String lockName) {
        try (PreparedStatement stmt = connection.prepareStatement(UNLOCK_SQL)) {
            stmt.setString(1, lockName);
            stmt.execute();
        } catch (SQLException e) {
            log.warn("Failed to release advisory lock '{}' cleanly: {}", lockName, e.getMessage());
            abortQuietly(connection);
        }
    }
}
