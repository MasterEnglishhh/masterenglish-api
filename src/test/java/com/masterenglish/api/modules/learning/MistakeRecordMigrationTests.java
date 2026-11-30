package com.masterenglish.api.modules.learning;

import static org.assertj.core.api.Assertions.*;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.modules.results.dto.request.*;
import com.masterenglish.api.modules.results.service.AttemptService;
import java.sql.SQLException;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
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
    @Autowired Flyway flyway;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttemptService attempts;
    UUID userId, otherUserId, attemptId;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        userId = insertUser();
        otherUserId = insertUser();
        attemptId =
                attempts.start(
                                userId,
                                UUID.randomUUID().toString(),
                                new StartAttemptRequest(
                                        new SourceRequest(
                                                "PRACTICE_SET",
                                                UUID.fromString(
                                                        "e5000000-0030-4000-8000-000000000001"),
                                                null,
                                                null),
                                        null,
                                        "PRACTICE"))
                        .attempt()
                        .id();
    }

    @Test
    void latestSchemaIsValidated() {
        assertThat(
                        jdbc.queryForObject(
                                "SELECT count(*) FROM flyway_schema_history WHERE version='32' AND success",
                                Integer.class))
                .isEqualTo(1);
    }

    @Test
    void lifecycleAndOwnershipConstraintsAreEnforced() {
        rejects("X", 1, 0, userId, "23514");
        rejects("OPEN", 0, 0, userId, "23514");
        rejects("OPEN", 1, 1, userId, "23514");
        rejects("RESOLVED", 1, 2, userId, "23514");
        rejects("OPEN", 1, 0, otherUserId, "23503");
        insert("OPEN", 1, 0, userId);
        rejects("OPEN", 1, 0, userId, "23505");
        jdbc.update(
                "UPDATE mistake_records SET status='IMPROVING',consecutive_correct_count=1 WHERE user_id=?",
                userId);
        jdbc.update(
                "UPDATE mistake_records SET status='RESOLVED',consecutive_correct_count=2,resolved_at=now() WHERE user_id=?",
                userId);
        assertThatThrownBy(
                        () ->
                                jdbc.update(
                                        "UPDATE mistake_records SET source_snapshot_id=? WHERE user_id=?",
                                        UUID.randomUUID(),
                                        userId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    private void rejects(String status, int wrong, int streak, UUID owner, String state) {
        assertThatThrownBy(() -> insert(status, wrong, streak, owner))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e ->
                                assertThat(
                                                ((SQLException)
                                                                NestedExceptionUtils
                                                                        .getMostSpecificCause(e))
                                                        .getSQLState())
                                        .isEqualTo(state));
    }

    private void insert(String status, int wrong, int streak, UUID owner) {
        jdbc.update(
                """
   INSERT INTO mistake_records(user_id,question_id,source_attempt_id,last_processed_attempt_id,status,wrong_count,
    consecutive_correct_count,last_wrong_at,source_snapshot_id,last_evaluated_at,last_evaluated_attempt_id,category,part_number,display_number)
   SELECT ?,s.question_id,s.attempt_id,s.attempt_id,?,?,?,now(),s.id,now(),s.attempt_id,s.category,s.part_number,s.display_number
   FROM attempt_question_snapshots s WHERE s.attempt_id=? AND s.position=1
   """,
                owner,
                status,
                wrong,
                streak,
                attemptId);
    }

    private UUID insertUser() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO users(id,email,password_hash,first_name,last_name,status,email_verified_at) VALUES (?,?,'x','M06','Schema','ACTIVE',now())",
                id,
                "m06-schema-" + id + "@example.com");
        jdbc.update("INSERT INTO user_roles(user_id,role_id) VALUES (?,1)", id);
        return id;
    }
}
