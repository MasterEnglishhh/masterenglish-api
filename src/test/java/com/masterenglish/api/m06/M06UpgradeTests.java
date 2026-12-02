package com.masterenglish.api.m06;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

class M06UpgradeTests {
    @Test
    void v30CorrectHistoryBackfillsResolvedWithoutRewritingResults() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var data =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(data);
            Flyway.configure().dataSource(data).target("13").load().migrate();
            jdbc.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            Flyway.configure().dataSource(data).target("30").load().migrate();
            jdbc.update(
                    """
                INSERT INTO attempt_answers(attempt_id,question_position,snapshot_id,selected_option_id,is_correct,answered_at)
                SELECT s.attempt_id,s.position,s.id,(s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid,true,now()
                FROM attempt_question_snapshots s JOIN attempts a ON a.id=s.attempt_id WHERE a.status='IN_PROGRESS'
                ON CONFLICT(attempt_id,question_position) DO UPDATE SET selected_option_id=EXCLUDED.selected_option_id,is_correct=true,answered_at=EXCLUDED.answered_at
                """);
            jdbc.update(
                    "UPDATE attempts SET status='SUBMITTED',submitted_at=now(),effective_finished_at=now(),submit_reason='MANUAL',answered_count=3,correct_count=3,score=100,duration_seconds=120 WHERE status='IN_PROGRESS'");
            String cloneSql =
                    new ClassPathResource("db/m06/m06_history_scale.sql")
                            .getContentAsString(StandardCharsets.UTF_8)
                            .replace("generate_series(1,499)", "generate_series(1,1)");
            new org.springframework.transaction.support.TransactionTemplate(
                            new org.springframework.jdbc.datasource.DataSourceTransactionManager(
                                    data))
                    .executeWithoutResult(
                            tx -> {
                                jdbc.execute(
                                        "CREATE TEMP TABLE m06_template(id uuid) ON COMMIT DROP");
                                jdbc.execute(
                                        "INSERT INTO m06_template SELECT id FROM attempts WHERE correct_count=3");
                                jdbc.execute(cloneSql);
                            });
            var before =
                    jdbc.queryForList("SELECT id,request_hash,score FROM attempts ORDER BY id");
            var answers =
                    jdbc.queryForList(
                            "SELECT attempt_id,snapshot_id,selected_option_id,is_correct FROM attempt_answers ORDER BY attempt_id,question_position");
            Flyway.configure().dataSource(data).target("32").load().migrate();
            assertThat(jdbc.queryForList("SELECT status FROM mistake_records", String.class))
                    .containsExactlyInAnyOrder("RESOLVED", "RESOLVED");
            assertThat(
                            jdbc.queryForList(
                                    "SELECT consecutive_correct_count FROM mistake_records",
                                    Integer.class))
                    .containsOnly(2);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM mistake_processed_attempts",
                                    Integer.class))
                    .isEqualTo(3);
            assertThat(jdbc.queryForList("SELECT id,request_hash,score FROM attempts ORDER BY id"))
                    .isEqualTo(before);
            assertThat(
                            jdbc.queryForList(
                                    "SELECT attempt_id,snapshot_id,selected_option_id,is_correct FROM attempt_answers ORDER BY attempt_id,question_position"))
                    .isEqualTo(answers);
            String projectionRows = "SELECT to_jsonb(m)::text FROM mistake_records m ORDER BY id";
            var mistakesAtV32 = jdbc.queryForList(projectionRows, String.class);
            var processedAtV32 =
                    jdbc.queryForList(
                            "SELECT * FROM mistake_processed_attempts ORDER BY attempt_id");
            var upgrade = Flyway.configure().dataSource(data).load();
            assertThat(upgrade.migrate().migrationsExecuted).isEqualTo(2);
            upgrade.validate();
            assertThat(upgrade.info().current().getVersion().getVersion()).isEqualTo("34");
            assertThat(jdbc.queryForList(projectionRows, String.class)).isEqualTo(mistakesAtV32);
            assertThat(
                            jdbc.queryForList(
                                    "SELECT * FROM mistake_processed_attempts ORDER BY attempt_id"))
                    .isEqualTo(processedAtV32);
            assertThat(jdbc.queryForList("SELECT id,request_hash,score FROM attempts ORDER BY id"))
                    .isEqualTo(before);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT enabled FROM feature_flags WHERE key='ai_tutor_chat'",
                                    Boolean.class))
                    .isFalse();
        }
    }

    @Test
    void invalidLegacyMistakeRollsBackBackfillInsteadOfDiscardingTheRecord() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var data =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(data);
            Flyway.configure().dataSource(data).target("13").load().migrate();
            jdbc.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            Flyway.configure().dataSource(data).target("31").load().migrate();
            jdbc.update(
                    """
                INSERT INTO mistake_records(user_id,question_id,source_attempt_id,last_processed_attempt_id,wrong_count,last_wrong_at)
                SELECT a.user_id,s.question_id,a.id,a.id,1,a.effective_finished_at
                FROM attempts a JOIN attempt_question_snapshots s ON s.attempt_id=a.id
                WHERE a.status='SUBMITTED' AND s.position=1
                """);
            String id = jdbc.queryForObject("SELECT id::text FROM mistake_records", String.class);
            assertThatThrownBy(() -> Flyway.configure().dataSource(data).load().migrate())
                    .isInstanceOf(org.flywaydb.core.api.FlywayException.class);
            assertThat(jdbc.queryForList("SELECT id::text FROM mistake_records", String.class))
                    .containsExactly(id);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM mistake_records WHERE source_snapshot_id IS NOT NULL",
                                    Integer.class))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM mistake_processed_attempts",
                                    Integer.class))
                    .isZero();
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM flyway_schema_history WHERE version='32'",
                                    Integer.class))
                    .isZero();
        }
    }

    @Test
    void upgradesV13HistoryAndPreservesExistingMistakeIds() throws Exception {
        try (var postgres = new PostgreSQLContainer("postgres:17")) {
            postgres.start();
            var data =
                    new DriverManagerDataSource(
                            postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
            var jdbc = new JdbcTemplate(data);
            Flyway.configure().dataSource(data).target("13").load().migrate();
            jdbc.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(StandardCharsets.UTF_8));
            Flyway.configure().dataSource(data).target("30").load().migrate();
            var before =
                    jdbc.queryForList("SELECT id,request_hash,score FROM attempts ORDER BY id");
            var snapshots =
                    jdbc.queryForList(
                            "SELECT id,question_snapshot::text,answer_key_snapshot::text FROM attempt_question_snapshots ORDER BY id");
            jdbc.update(
                    """
                INSERT INTO mistake_records(user_id,question_id,source_attempt_id,last_processed_attempt_id,wrong_count,last_wrong_at)
                SELECT a.user_id,s.question_id,a.id,a.id,1,a.effective_finished_at
                FROM attempts a JOIN attempt_question_snapshots s ON s.attempt_id=a.id
                WHERE a.status='SUBMITTED' AND s.position=2
                """);
            var id = jdbc.queryForObject("SELECT id::text FROM mistake_records", String.class);
            Flyway.configure().dataSource(data).load().migrate();
            assertThat(jdbc.queryForList("SELECT id,request_hash,score FROM attempts ORDER BY id"))
                    .isEqualTo(before);
            assertThat(
                            jdbc.queryForList(
                                    "SELECT id,question_snapshot::text,answer_key_snapshot::text FROM attempt_question_snapshots ORDER BY id"))
                    .isEqualTo(snapshots);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM mistake_records", Integer.class))
                    .isEqualTo(2);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM mistake_records WHERE id::text=? AND source_snapshot_id IS NOT NULL",
                                    Integer.class,
                                    id))
                    .isEqualTo(1);
            assertThat(
                            jdbc.queryForObject(
                                    "SELECT count(*) FROM mistake_processed_attempts",
                                    Integer.class))
                    .isEqualTo(1);
        }
    }
}
