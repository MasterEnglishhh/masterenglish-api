package com.masterenglish.api.modules.learning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.service.AttemptService;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MistakeRecordMigrationTests {

    private static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AttemptService attempts;

    private UUID userId;
    private UUID otherUserId;
    private UUID attemptId;
    private UUID questionId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        userId = insertUser("mig-owner");
        otherUserId = insertUser("mig-other");
        attemptId =
                attempts.start(
                                userId,
                                UUID.randomUUID().toString(),
                                new StartAttemptRequest(
                                        new SourceRequest("PRACTICE_SET", S01, null, null),
                                        null,
                                        "PRACTICE"))
                        .attempt()
                        .id();
        questionId =
                jdbc.queryForObject(
                        "SELECT question_id FROM attempt_question_snapshots WHERE attempt_id = ? AND position = 1",
                        UUID.class,
                        attemptId);
    }

    @Test
    void v22AppliesAndValidates() {
        Integer v22Count =
                jdbc.queryForObject(
                        "SELECT count(*) FROM flyway_schema_history WHERE version = '22' AND success = true",
                        Integer.class);
        assertThat(v22Count).isEqualTo(1);
        // Context startup ran Hibernate ddl-auto=validate against V22; both tables must be
        // queryable.
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mistake_records", Integer.class))
                .isNotNegative();
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM mistake_processed_attempts", Integer.class))
                .isNotNegative();
    }

    @Test
    void constraints() {
        Timestamp now = Timestamp.from(Instant.now());

        // status = 'X' -> 23514 (mistake_records_c3)
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_records"
                                                + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                                                + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                                                + " VALUES (?, ?, ?, ?, 'X', 1, 0, ?)",
                                        userId,
                                        questionId,
                                        attemptId,
                                        attemptId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        // wrong_count = 0 -> 23514 (mistake_records_c4)
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_records"
                                                + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                                                + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                                                + " VALUES (?, ?, ?, ?, 'OPEN', 0, 0, ?)",
                                        userId,
                                        questionId,
                                        attemptId,
                                        attemptId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        // OPEN with consecutive_correct_count = 1 -> 23514 (mistake_records_c5)
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_records"
                                                + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                                                + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                                                + " VALUES (?, ?, ?, ?, 'OPEN', 1, 1, ?)",
                                        userId,
                                        questionId,
                                        attemptId,
                                        attemptId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        // Valid insert then duplicate (user_id, question_id) -> 23505 (mistake_records_c2)
        jdbc.update(
                "INSERT INTO mistake_records"
                        + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                        + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                        + " VALUES (?, ?, ?, ?, 'OPEN', 1, 0, ?)",
                userId,
                questionId,
                attemptId,
                attemptId,
                now);

        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_records"
                                                + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                                                + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                                                + " VALUES (?, ?, ?, ?, 'OPEN', 1, 0, ?)",
                                        userId,
                                        questionId,
                                        attemptId,
                                        attemptId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23505"));
    }

    @Test
    void ownershipForeignKey() {
        Timestamp now = Timestamp.from(Instant.now());

        // Guard with user_id != attempt owner -> 23503
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_processed_attempts (attempt_id, user_id, processed_at)"
                                                + " VALUES (?, ?, ?)",
                                        attemptId,
                                        otherUserId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23503"));

        // mistake_records with user_id != source_attempt owner -> 23503
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "INSERT INTO mistake_records"
                                                + " (user_id, question_id, source_attempt_id, last_processed_attempt_id,"
                                                + " status, wrong_count, consecutive_correct_count, last_wrong_at)"
                                                + " VALUES (?, ?, ?, ?, 'OPEN', 1, 0, ?)",
                                        otherUserId,
                                        questionId,
                                        attemptId,
                                        attemptId,
                                        now))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23503"));
    }

    private UUID insertUser(String prefix) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users (id, email, password_hash, first_name, last_name, status, email_verified_at)"
                        + " VALUES (?, ?, ?, 'Mig', 'Test', 'ACTIVE', NOW())",
                id,
                prefix + "-" + id.toString().substring(0, 8) + "@example.com",
                "$2a$12$e8YkC6XQ8XbY0u9VqT6eIeaFmP/2eZ.z1c8yU2MvX3mN.rLw5QkOe");
        jdbc.update("INSERT INTO user_roles(user_id, role_id) VALUES (?, 1)", id);
        return id;
    }

    private static String sqlState(Throwable ex) {
        Throwable specific = NestedExceptionUtils.getMostSpecificCause(ex);
        return specific instanceof SQLException sqlEx ? sqlEx.getSQLState() : null;
    }
}
