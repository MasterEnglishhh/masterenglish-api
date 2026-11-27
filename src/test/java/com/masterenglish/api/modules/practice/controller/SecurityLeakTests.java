package com.masterenglish.api.modules.practice.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SecurityLeakTests {

    static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    static final List<String> SEED_SETS =
            List.of(
                    "e5000000-0030-4000-8000-000000000001",
                    "e5000000-0030-4000-8000-000000000002",
                    "e5000000-0030-4000-8000-000000000003");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private EntityManager entityManager;

    private MockMvc mockMvc;
    private UserPrincipal learner;

    @BeforeEach
    void setUp() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
        jdbc.update(
                "INSERT INTO user_roles(user_id, role_id) VALUES (?, 1) ON CONFLICT DO NOTHING",
                SEED_USER);
        User seedUser = userRepository.findById(SEED_USER).orElseThrow();
        seedUser.addRole(entityManager.find(Role.class, (short) 1));
        learner = UserPrincipal.create(seedUser);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void catalogNeverContainsQuestionText() throws Exception {
        StringBuilder combined = new StringBuilder();
        combined.append(
                mockMvc.perform(get("/api/v1/practice-sets").with(user(learner)))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());
        for (String setId : SEED_SETS) {
            combined.append('\n')
                    .append(
                            mockMvc.perform(
                                            get("/api/v1/practice-sets/" + setId)
                                                    .with(user(learner)))
                                    .andExpect(status().isOk())
                                    .andReturn()
                                    .getResponse()
                                    .getContentAsString());
        }
        String payload =
                combined.toString()
                        .replace("Seed TOEIC mixed (P1-P7)", "")
                        .replace("Seed vocabulary - resilient", "")
                        .replace("Seed grammar - prepositions of time", "");

        List<String> prompts =
                jdbc.queryForList(
                        "SELECT prompt FROM questions WHERE id::text LIKE 'e5000000-%' AND prompt IS NOT NULL",
                        String.class);
        List<String> optionBodies =
                jdbc.queryForList(
                        "SELECT body FROM question_options WHERE id::text LIKE 'e5000000-%' AND length(body) >= 8",
                        String.class);
        assertThat(prompts).isNotEmpty();
        assertThat(optionBodies).isNotEmpty();

        for (String prompt : prompts) {
            assertThat(payload).doesNotContain(prompt);
        }
        for (String body : optionBodies) {
            assertThat(payload).doesNotContain(body);
        }
        assertThat(payload)
                .doesNotContain("selectionConfig")
                .doesNotContain("publishedRevisionId")
                .doesNotContain("correctOptionId")
                .doesNotContain("explanation");
    }
}
