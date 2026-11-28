package com.masterenglish.api.modules.results.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.StartResult;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.flywaydb.core.Flyway;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        properties =
                "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                        + "com.masterenglish.api.modules.results.repository.SnapshotWriterTests$SqlRecorder")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class SnapshotWriterTests {

    private static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;

    private UUID userId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        userId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)"
                        + " VALUES (?, ?, ?, 'Writer', 'Test', 'ACTIVE', NOW())",
                userId,
                "writer-" + userId.toString().substring(0, 8) + "@example.com",
                "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", userId);
        SqlRecorder.clear();
    }

    @AfterEach
    void tearDown() {
        SqlRecorder.disable();
    }

    @Test
    void fullTestUsesFiveStatements() {
        SqlRecorder.enable();
        StartResult result =
                attempts.start(
                        userId,
                        UUID.randomUUID().toString(),
                        new StartAttemptRequest(
                                new SourceRequest("PRACTICE_SET", S01, null, null),
                                null,
                                "PRACTICE"));
        List<String> executed = SqlRecorder.snapshot();
        SqlRecorder.disable();

        UUID attemptId = result.attempt().id();
        assertThat(result.created()).isTrue();

        List<String> insertStatements =
                executed.stream()
                        .filter(
                                sql -> {
                                    String normalized = sql.toLowerCase(Locale.ROOT).trim();
                                    return normalized.startsWith("insert into attempt")
                                            || normalized.startsWith("with inserted_q as");
                                })
                        .toList();
        assertThat(insertStatements).hasSize(5);

        assertThat(countForAttempt("attempts", "id", attemptId)).isEqualTo(1);
        assertThat(countForAttempt("attempt_group_snapshots", "attempt_id", attemptId))
                .isEqualTo(5);
        assertThat(countForAttempt("attempt_question_snapshots", "attempt_id", attemptId))
                .isEqualTo(24);
        assertThat(countForAttempt("attempt_answers", "attempt_id", attemptId)).isEqualTo(24);
        assertThat(countForAttempt("attempt_snapshot_options", "attempt_id", attemptId))
                .isEqualTo(94);
        assertThat(countForAttempt("attempt_media_refs", "attempt_id", attemptId)).isEqualTo(8);
        assertThat(countForAttempt("attempt_source_topics", "attempt_id", attemptId)).isZero();
    }

    private int countForAttempt(String table, String idCol, UUID attemptId) {
        Integer n =
                jdbc.queryForObject(
                        "SELECT count(*) FROM " + table + " WHERE " + idCol + " = ?",
                        Integer.class,
                        attemptId);
        return n != null ? n : 0;
    }

    public static class SqlRecorder implements StatementInspector {
        private static final ThreadLocal<Boolean> ENABLED =
                ThreadLocal.withInitial(() -> Boolean.FALSE);
        private static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

        public static void enable() {
            STATEMENTS.clear();
            ENABLED.set(Boolean.TRUE);
        }

        public static void disable() {
            ENABLED.remove();
        }

        public static void clear() {
            STATEMENTS.clear();
        }

        public static List<String> snapshot() {
            return List.copyOf(STATEMENTS);
        }

        @Override
        public String inspect(String sql) {
            if (Boolean.TRUE.equals(ENABLED.get()) && sql != null) {
                STATEMENTS.add(sql);
            }
            return sql;
        }
    }
}
