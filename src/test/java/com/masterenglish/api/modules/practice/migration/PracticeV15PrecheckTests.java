package com.masterenglish.api.modules.practice.migration;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.DriverManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * V15 must stop when a V13 snapshot has no correct option (brief T1 §11.2). Own container: it fails
 * the migration.
 */
@Testcontainers
class PracticeV15PrecheckTests {
    @Container
    static final PostgreSQLContainer postgres =
            new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Test
    void precheckAbortsOnMissingCorrectOption() throws Exception {
        Flyway.configure()
                .dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("24")
                .load()
                .migrate();
        try (Connection c =
                        DriverManager.getConnection(
                                postgres.getJdbcUrl(),
                                postgres.getUsername(),
                                postgres.getPassword());
                var st = c.createStatement()) {
            st.execute(
                    new ClassPathResource("db/m05-upgrade/v13_grammar_fixture.sql")
                            .getContentAsString(UTF_8));
            st.executeUpdate(
                    "UPDATE attempt_snapshot_options SET is_correct = FALSE"
                            + " WHERE attempt_id = 'e5200000-0040-4000-8000-000000000001' AND question_position = 1");
        }
        assertThatThrownBy(
                        () ->
                                Flyway.configure()
                                        .dataSource(
                                                postgres.getJdbcUrl(),
                                                postgres.getUsername(),
                                                postgres.getPassword())
                                        .locations("classpath:db/migration")
                                        .load()
                                        .migrate())
                .hasMessageContaining("không có đúng một lựa chọn đúng");
    }
}
