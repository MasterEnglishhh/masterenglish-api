package com.masterenglish.api.config;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.modules.identity.service.AuthSessionService;
import com.masterenglish.api.modules.practice.dto.request.PracticeSetQuery;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetSummaryResponse;
import com.masterenglish.api.modules.practice.service.PracticeCatalogService;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.GroupResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.MaterialResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.OptionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.QuestionResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SavedAnswerResponse;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse.SourceResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.AnswerResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.GroupResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.OptionTranscriptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.PromptTranscriptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.QuestionResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse.ReviewResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSubmitResponse;
import com.masterenglish.api.modules.results.dto.response.PartBreakdownResultResponse;
import com.masterenglish.api.modules.results.dto.response.RefResponse;
import com.masterenglish.api.modules.results.dto.response.ResultSummaryResponse;
import com.masterenglish.api.modules.results.dto.response.SaveAnswerResponse;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@ConditionalOnBean({PracticeCatalogService.class, AuthSessionService.class, JsonMapper.class})
public class ApplicationWarmupRunner implements ApplicationRunner {

    private static final UUID NIL = new UUID(0L, 0L);

    private final PracticeCatalogService practiceCatalogService;
    private final AuthSessionService authSessionService;
    private final JsonMapper jsonMapper;

    public ApplicationWarmupRunner(
            PracticeCatalogService practiceCatalogService,
            AuthSessionService authSessionService,
            JsonMapper jsonMapper) {
        this.practiceCatalogService = practiceCatalogService;
        this.authSessionService = authSessionService;
        this.jsonMapper = jsonMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            PracticeSetQuery catalogQuery = new PracticeSetQuery("TOEIC", null, null, null, null);
            PageRequest pageRequest = PageRequest.of(0, 20);
            for (int i = 0; i < 3; i++) {
                practiceCatalogService.list(catalogQuery, pageRequest);
            }
            authSessionService.findActiveSessionUser(NIL, 0);
            warmupJsonSerializers();
        } catch (Exception ex) {
            log.debug("Application warmup skipped: {}", ex.getMessage());
        }
    }

    private void warmupJsonSerializers() {
        PracticeSetSummaryResponse summaryItem =
                new PracticeSetSummaryResponse(
                        NIL, "TOEIC", "warmup", 5, "MEDIUM", "FIXED", 1, 0, null);
        jsonMapper.writeValueAsString(
                new PageResponse<>(List.of(summaryItem), 0, 20, 1L, 1, false));

        SourceResponse source = new SourceResponse("PRACTICE_SET", NIL, List.of());
        MaterialResponse material =
                new MaterialResponse("passage", "PASSAGE", 1, null, jsonMapper.createObjectNode());
        OptionResponse option = new OptionResponse(NIL, "A", "warmup");
        RefResponse ref = new RefResponse("passage", null);
        GroupResponse group =
                new GroupResponse(NIL, 1, 3, "CONVERSATION", "warmup", 2, List.of(material));
        QuestionResponse question =
                new QuestionResponse(
                        NIL,
                        1,
                        1,
                        NIL,
                        3,
                        "STANDARD",
                        "TEXT",
                        "warmup",
                        null,
                        null,
                        List.of(ref),
                        List.of(material),
                        List.of(option));
        ActiveAttemptResponse active =
                new ActiveAttemptResponse(
                        NIL,
                        "TOEIC",
                        "PRACTICE",
                        "IN_PROGRESS",
                        source,
                        1,
                        Instant.EPOCH,
                        Instant.EPOCH,
                        null,
                        List.of(group),
                        List.of(question),
                        Map.of(NIL, new SavedAnswerResponse(null, 0)));
        jsonMapper.writeValueAsString(active);

        ResultSummaryResponse resultSummary =
                ResultSummaryResponse.of(
                        1,
                        1,
                        1,
                        100,
                        0,
                        1,
                        List.of(PartBreakdownResultResponse.of(5, 1, 1, 1)),
                        Instant.EPOCH,
                        Instant.EPOCH,
                        "MANUAL",
                        1);
        GroupResultResponse groupResult =
                new GroupResultResponse(
                        NIL,
                        1,
                        3,
                        "CONVERSATION",
                        "warmup",
                        2,
                        List.of(material),
                        List.of(material));
        ReviewResponse review =
                new ReviewResponse(
                        NIL,
                        "A",
                        "warmup",
                        List.of(ref),
                        List.of(new OptionTranscriptResponse("A", "M-Am", "warmup")),
                        new PromptTranscriptResponse("W-Am", "warmup"));
        QuestionResultResponse questionResult =
                new QuestionResultResponse(
                        NIL,
                        1,
                        1,
                        NIL,
                        3,
                        "STANDARD",
                        "TEXT",
                        "warmup",
                        null,
                        null,
                        List.of(ref),
                        List.of(material),
                        List.of(option),
                        new AnswerResultResponse(NIL, true),
                        review);
        AttemptResultResponse attemptResult =
                new AttemptResultResponse(
                        NIL,
                        "TOEIC",
                        "PRACTICE",
                        "SUBMITTED",
                        source,
                        resultSummary,
                        List.of(groupResult),
                        List.of(questionResult));
        jsonMapper.writeValueAsString(attemptResult);

        jsonMapper.writeValueAsString(
                new AttemptSubmitResponse(
                        NIL, "SUBMITTED", resultSummary, "/api/v1/attempts/0/results"));
        jsonMapper.writeValueAsString(new SaveAnswerResponse(NIL, NIL, 1, Instant.EPOCH));
    }
}
