package com.masterenglish.api.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PostgresAdvisoryJobLockTests {

    private DataSource dataSource;
    private Connection connection;
    private PreparedStatement tryLockStmt;
    private PreparedStatement unlockStmt;
    private ResultSet resultSet;
    private PostgresAdvisoryJobLock jobLock;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = mock(DataSource.class);
        connection = mock(Connection.class);
        tryLockStmt = mock(PreparedStatement.class);
        unlockStmt = mock(PreparedStatement.class);
        resultSet = mock(ResultSet.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement(anyString())).thenReturn(tryLockStmt, unlockStmt);
        when(tryLockStmt.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);

        jobLock = new PostgresAdvisoryJobLock(dataSource);
    }

    @Test
    void runIfAcquired_runsTaskAndUnlocksWhenLockGranted() throws Exception {
        when(resultSet.getBoolean(1)).thenReturn(true);
        AtomicBoolean ran = new AtomicBoolean(false);

        boolean acquired = jobLock.runIfAcquired("cleanup-job", () -> ran.set(true));

        assertThat(acquired).isTrue();
        assertThat(ran).isTrue();
        verify(tryLockStmt).setString(1, "cleanup-job");
        verify(unlockStmt).setString(1, "cleanup-job");
        verify(unlockStmt).execute();
        verify(connection).close();
    }

    @Test
    void runIfAcquired_skipsTaskWhenLockHeldElsewhere() throws Exception {
        when(resultSet.getBoolean(1)).thenReturn(false);
        AtomicBoolean ran = new AtomicBoolean(false);

        boolean acquired = jobLock.runIfAcquired("cleanup-job", () -> ran.set(true));

        assertThat(acquired).isFalse();
        assertThat(ran).isFalse();
        verify(unlockStmt, never()).execute();
        verify(connection).close();
    }

    @Test
    void runIfAcquired_unlocksEvenWhenTaskThrows() throws Exception {
        when(resultSet.getBoolean(1)).thenReturn(true);

        assertThatThrownBy(
                        () ->
                                jobLock.runIfAcquired(
                                        "cleanup-job",
                                        () -> {
                                            throw new IllegalStateException("boom");
                                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        verify(unlockStmt, times(1)).execute();
        verify(connection).close();
    }
}
