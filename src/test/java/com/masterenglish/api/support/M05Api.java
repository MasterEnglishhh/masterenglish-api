package com.masterenglish.api.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.infrastructure.security.UserPrincipal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Thin MockMvc client for M05 practice/attempt endpoints. */
public final class M05Api {

    private final MockMvc mockMvc;
    private final ObjectMapper mapper = new ObjectMapper();

    public M05Api(MockMvc mockMvc) {
        this.mockMvc = mockMvc;
    }

    public MvcResult start(UserPrincipal learner, Object body, UUID idempotencyKey)
            throws Exception {
        String json = body instanceof String s ? s : mapper.writeValueAsString(body);
        var req =
                post("/api/v1/attempts")
                        .with(user(learner))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json);
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey.toString());
        }
        return mockMvc.perform(req).andReturn();
    }

    public MvcResult startPracticeSet(
            UserPrincipal learner, UUID setId, String mode, UUID idempotencyKey) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("source", Map.of("type", "PRACTICE_SET", "practiceSetId", setId.toString()));
        if (mode != null) {
            body.put("mode", mode);
        }
        return start(learner, body, idempotencyKey);
    }

    public MvcResult getAttempt(UserPrincipal learner, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/attempts/{id}", attemptId).with(user(learner)))
                .andReturn();
    }

    public MvcResult put(
            UserPrincipal learner,
            UUID attemptId,
            UUID snapshotId,
            UUID selectedOptionId,
            int expectedVersion,
            UUID idempotencyKey)
            throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("selectedOptionId", selectedOptionId != null ? selectedOptionId.toString() : null);
        body.put("expectedVersion", expectedVersion);
        var req =
                MockMvcRequestBuilders.put(
                                "/api/v1/attempts/{a}/answers/{s}", attemptId, snapshotId)
                        .with(user(learner))
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body));
        if (idempotencyKey != null) {
            req.header("Idempotency-Key", idempotencyKey.toString());
        }
        return mockMvc.perform(req).andReturn();
    }

    public MvcResult submit(UserPrincipal learner, UUID attemptId) throws Exception {
        return mockMvc.perform(
                        post("/api/v1/attempts/{id}/submit", attemptId)
                                .with(user(learner))
                                .with(csrf()))
                .andReturn();
    }

    public MvcResult results(UserPrincipal learner, UUID attemptId) throws Exception {
        return mockMvc.perform(get("/api/v1/attempts/{id}/results", attemptId).with(user(learner)))
                .andReturn();
    }

    public MvcResult media(UserPrincipal learner, UUID attemptId, UUID mediaAssetId)
            throws Exception {
        return mockMvc.perform(
                        get("/api/v1/attempts/{a}/media/{m}", attemptId, mediaAssetId)
                                .with(user(learner)))
                .andReturn();
    }

    public MvcResult catalog(UserPrincipal learner, String category, Integer partNumber)
            throws Exception {
        var req = get("/api/v1/practice-sets").with(user(learner));
        if (category != null) {
            req.param("category", category);
        }
        if (partNumber != null) {
            req.param("partNumber", partNumber.toString());
        }
        return mockMvc.perform(req).andReturn();
    }

    public MvcResult statisticsTopics(UserPrincipal learner, String category, String view)
            throws Exception {
        var req = get("/api/v1/attempts/statistics/topics").with(user(learner));
        if (category != null) {
            req.param("category", category);
        }
        if (view != null) {
            req.param("view", view);
        }
        return mockMvc.perform(req).andReturn();
    }
}
