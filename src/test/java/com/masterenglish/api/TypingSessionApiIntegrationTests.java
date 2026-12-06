package com.masterenglish.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.masterenglish.api.infrastructure.security.UserPrincipal;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.vocabulary.repository.DeckRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseRepository;
import com.masterenglish.api.modules.vocabulary.service.VocabularySeedService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class TypingSessionApiIntegrationTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private EntityManager entityManager;
    @Autowired private VocabularySeedService seedService;
    @Autowired private DeckRepository deckRepository;
    @Autowired private WordSenseRepository wordSenseRepository;
    @Autowired private JsonMapper jsonMapper;

    private MockMvc mockMvc;
    private User learner;
    private UUID publishedDeckId;
    private UUID wordSenseId;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        Role learnerRole = entityManager.find(Role.class, (short) 1);
        Role adminRole = entityManager.find(Role.class, (short) 2);

        learner =
                new User(
                        "typing-learner@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Typing",
                        "Learner");
        learner.addRole(learnerRole);
        learner.markEmailVerified(Instant.now());
        learner = userRepository.saveAndFlush(learner);

        User admin =
                new User(
                        "typing-admin@example.com",
                        passwordEncoder.encode("Password123!@#"),
                        "Typing",
                        "Admin");
        admin.addRole(adminRole);
        admin.markEmailVerified(Instant.now());
        admin = userRepository.saveAndFlush(admin);

        seedService.seedVocabularyData(admin.getId());
        publishedDeckId =
                deckRepository.findAll(PageRequest.of(0, 1)).getContent().getFirst().getId();
        wordSenseId =
                wordSenseRepository.findAll(PageRequest.of(0, 1)).getContent().getFirst().getId();
    }

    @Test
    void startCompleteAndSummary_enforceValidationConstraintsAndDoubleSubmit() throws Exception {
        // 1. Invalid mode fails Bean Validation (400).
        mockMvc.perform(
                        post("/api/v1/vocabulary/typing-sessions")
                                .with(csrf())
                                .with(user(UserPrincipal.create(learner)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        jsonMapper.writeValueAsString(
                                                Map.of(
                                                        "deckId",
                                                        publishedDeckId,
                                                        "mode",
                                                        "INVALID_MODE",
                                                        "difficulty",
                                                        "STANDARD"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));

        // 2. Non-existent deck returns 404.
        mockMvc.perform(
                        post("/api/v1/vocabulary/typing-sessions")
                                .with(csrf())
                                .with(user(UserPrincipal.create(learner)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(
                                        jsonMapper.writeValueAsString(
                                                Map.of(
                                                        "deckId",
                                                        UUID.randomUUID(),
                                                        "mode",
                                                        "SPEED_STRIKE",
                                                        "difficulty",
                                                        "STANDARD"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        // 3. Valid start returns 200 and sessionId.
        MvcResult startRes =
                mockMvc.perform(
                                post("/api/v1/vocabulary/typing-sessions")
                                        .with(csrf())
                                        .with(user(UserPrincipal.create(learner)))
                                        .contentType(MediaType.APPLICATION_JSON)
                                        .content(
                                                jsonMapper.writeValueAsString(
                                                        Map.of(
                                                                "deckId",
                                                                publishedDeckId,
                                                                "mode",
                                                                "SPEED_STRIKE",
                                                                "difficulty",
                                                                "STANDARD"))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.sessionId").isNotEmpty())
                        .andReturn();
        String sessionId =
                String.valueOf(
                        jsonMapper
                                .readValue(
                                        startRes.getResponse().getContentAsByteArray(), Map.class)
                                .get("sessionId"));

        // 4. Complete session persists to V37 constrained tables.
        String completeBody =
                """
                {
                  "durationMs": 12000,
                  "waveReached": 2,
                  "maxCombo": 4,
                  "totalKeystrokes": 25,
                  "correctKeystrokes": 20,
                  "items": [
                    {
                      "wordSenseId": "%s",
                      "outcome": "CLEARED",
                      "typedMs": 1100,
                      "mistakes": 0
                    }
                  ]
                }
                """
                        .formatted(wordSenseId);

        mockMvc.perform(
                        post("/api/v1/vocabulary/typing-sessions/" + sessionId + "/complete")
                                .with(csrf())
                                .with(user(UserPrincipal.create(learner)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(completeBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.score").value(220))
                .andExpect(jsonPath("$.accuracyPct").value(80));

        // 5. Double-submit fails with 409 CONFLICT.
        mockMvc.perform(
                        post("/api/v1/vocabulary/typing-sessions/" + sessionId + "/complete")
                                .with(csrf())
                                .with(user(UserPrincipal.create(learner)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(completeBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        // 6. Summary aggregates from DB.
        MvcResult summaryRes =
                mockMvc.perform(
                                get("/api/v1/vocabulary/typing-sessions/summary")
                                        .with(user(UserPrincipal.create(learner))))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.bestScore").value(220))
                        .andExpect(jsonPath("$.avgAccuracy").value(80))
                        .andExpect(jsonPath("$.totalSessions").value(1))
                        .andReturn();
        assertThat(summaryRes.getResponse().getContentAsString()).contains("\"totalSessions\":1");
    }
}
