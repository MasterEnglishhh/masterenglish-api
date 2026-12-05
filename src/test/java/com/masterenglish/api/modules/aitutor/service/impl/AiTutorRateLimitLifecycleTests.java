package com.masterenglish.api.modules.aitutor.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.events.AiTutorEvents;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.common.events.VocabularyEvents;
import com.masterenglish.api.config.AiProperties;
import com.masterenglish.api.infrastructure.ai.OpenAiCompatibleAiGeneration;
import com.masterenglish.api.modules.aitutor.dto.request.ExplainQuestionRequest;
import com.masterenglish.api.modules.aitutor.dto.response.TutorResultResponse;
import com.masterenglish.api.modules.aitutor.entity.TutorCall;
import com.masterenglish.api.modules.aitutor.entity.TutorQuota;
import com.masterenglish.api.modules.aitutor.repository.TutorCallRepository;
import com.masterenglish.api.modules.aitutor.repository.TutorQuotaRepository;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AiTutorRateLimitLifecycleTests {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void http429PersistsFailedRateLimitedReleasesTokenReservationAndReplaysWithoutRetry()
            throws Exception {
        AtomicInteger providerCalls = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/v1/chat/completions",
                exchange -> {
                    providerCalls.incrementAndGet();
                    byte[] body =
                            """
                            {"error":{"code":429,"message":"Too many requests"}}
                            """
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Retry-After", "30");
                    exchange.sendResponseHeaders(429, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();

        ObjectMapper json = new ObjectMapper();
        AiProperties properties =
                new AiProperties(
                        true,
                        "openai-compatible",
                        "gemini-3.1-flash-lite",
                        "synthetic-key",
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                        Duration.ofSeconds(1),
                        Duration.ofSeconds(5),
                        6_000,
                        1_000,
                        65_536,
                        false,
                        32_768,
                        8,
                        250_000L,
                        1_500_000L,
                        "v1");
        OpenAiCompatibleAiGeneration provider =
                new OpenAiCompatibleAiGeneration(properties, json, HttpClient.newHttpClient());
        TutorBudget budget = new TutorBudget(properties);

        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        UUID revisionId = UUID.randomUUID();

        AiTutorEvents.Policy policy =
                new AiTutorEvents.Policy(10L, 300L, 70_000L, 2_100_000L, 30_000L, 900_000L, 1L, 2L);
        TutorQuota quotaEntity = mock(TutorQuota.class);
        when(quotaEntity.getVersion()).thenReturn(1L);
        when(quotaEntity.policy()).thenReturn(policy);
        when(quotaEntity.getUserDailyRequests()).thenReturn(10L);
        when(quotaEntity.getGlobalDailyRequests()).thenReturn(300L);
        when(quotaEntity.getUserDailyTokens()).thenReturn(70_000L);
        when(quotaEntity.getGlobalDailyTokens()).thenReturn(2_100_000L);
        when(quotaEntity.getUserDailyCostMicros()).thenReturn(30_000L);
        when(quotaEntity.getGlobalDailyCostMicros()).thenReturn(900_000L);

        TutorQuotaRepository quotaRepo = mock(TutorQuotaRepository.class);
        when(quotaRepo.lockPolicy()).thenReturn(quotaEntity);
        when(quotaRepo.findById(1)).thenReturn(Optional.of(quotaEntity));

        AtomicReference<TutorCall> storedCall = new AtomicReference<>();
        TutorCallRepository callRepo = mock(TutorCallRepository.class);
        when(callRepo.findByUserIdAndIdempotencyKey(userId, key))
                .thenAnswer(inv -> Optional.ofNullable(storedCall.get()));
        when(callRepo.save(any(TutorCall.class)))
                .thenAnswer(
                        inv -> {
                            TutorCall call = inv.getArgument(0);
                            storedCall.set(call);
                            return call;
                        });
        when(callRepo.findById(any()))
                .thenAnswer(
                        inv ->
                                Optional.ofNullable(storedCall.get())
                                        .filter(c -> c.getId().equals(inv.getArgument(0))));
        when(callRepo.findByIdAndUserId(any(), eq(userId)))
                .thenAnswer(
                        inv ->
                                Optional.ofNullable(storedCall.get())
                                        .filter(c -> c.getId().equals(inv.getArgument(0))));
        when(callRepo.expired(any())).thenReturn(List.of());
        when(callRepo.concurrent(eq(userId), anyBoolean()))
                .thenAnswer(
                        inv -> {
                            TutorCall c = storedCall.get();
                            return c != null && c.active() ? 1L : 0L;
                        });
        when(callRepo.usage(any(), any()))
                .thenAnswer(
                        inv -> {
                            TutorCall c = storedCall.get();
                            if (c == null) {
                                return Optional.empty();
                            }
                            return Optional.of(
                                    new TutorCallRepository.Usage() {
                                        @Override
                                        public long getRequests() {
                                            return 1L;
                                        }

                                        @Override
                                        public long getTokens() {
                                            long reserved =
                                                    c.active()
                                                            ? (long) c.getReservedInput()
                                                                    + c.getReservedOutput()
                                                            : 0L;
                                            return (long) c.getInputTokens()
                                                    + c.getOutputTokens()
                                                    + reserved;
                                        }

                                        @Override
                                        public long getCost() {
                                            long reserved =
                                                    c.active() ? c.getReservedCostMicros() : 0L;
                                            return c.getEstimatedCostMicros() + reserved;
                                        }
                                    });
                        });

        AiTutorEvents flags = mock(AiTutorEvents.class);
        when(flags.enabled(anyBoolean())).thenReturn(true);

        ContentEvents content = mock(ContentEvents.class);
        when(content.isTutorProcessingAllowed(eq(List.of(revisionId)), anyBoolean()))
                .thenReturn(true);

        ObjectNode trusted = json.createObjectNode();
        trusted.put("schemaVersion", 2);
        trusted.put("category", "GRAMMAR");
        trusted.putNull("partNumber");
        trusted.put("questionKind", "MULTIPLE_CHOICE");
        trusted.put("prompt", "She ___ to school every day.");
        trusted.putArray("options").addObject().put("label", "A").put("body", "go");
        trusted.withArray("options").addObject().put("label", "B").put("body", "goes");
        trusted.put("selectedOptionLabel", "A");
        trusted.put("answerOutcome", "INCORRECT");
        trusted.put("correctOptionLabel", "B");
        trusted.put("canonicalExplanation", "Third-person singular takes goes.");
        trusted.putArray("evidence");
        trusted.putArray("contextLimitations");

        ResultsEvents results = mock(ResultsEvents.class);
        when(results.getTutorContext(userId, attemptId, snapshotId))
                .thenReturn(
                        new ResultsEvents.TutorQuestionContext(
                                trusted, List.of(revisionId), List.of(), List.of()));

        Clock clock = Clock.fixed(Instant.parse("2026-12-05T16:00:00Z"), ZoneOffset.UTC);
        AiRequestLedger ledger =
                new AiRequestLedger(
                        quotaRepo, callRepo, flags, content, budget, json, provider, clock);
        AiTutorServiceImpl service =
                new AiTutorServiceImpl(
                        ledger,
                        results,
                        content,
                        mock(GrammarEvents.class),
                        mock(VocabularyEvents.class),
                        provider,
                        callRepo,
                        json,
                        budget,
                        new AiPromptBuilder(json),
                        new AiOutputValidator());

        ExplainQuestionRequest request =
                new ExplainQuestionRequest(
                        attemptId, snapshotId, ExplainQuestionRequest.Intent.EXPLAIN_MISTAKE, "vi");

        TutorResultResponse first = service.explain(userId, key, request);
        assertThat(providerCalls.get()).isEqualTo(1);
        assertThat(first.status()).isEqualTo("FAILED");
        assertThat(first.errorCode()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(first.answer()).isNull();

        TutorCall persisted = storedCall.get();
        assertThat(persisted).isNotNull();
        assertThat(persisted.getStatus()).isEqualTo("FAILED");
        assertThat(persisted.getErrorCode()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
        assertThat(persisted.getInputTokens()).isZero();
        assertThat(persisted.getOutputTokens()).isZero();
        assertThat(persisted.getEstimatedCostMicros()).isZero();
        assertThat(service.status(userId).remainingRequests()).isEqualTo(9L);

        TutorResultResponse replay = service.explain(userId, key, request);
        assertThat(replay).isEqualTo(first);
        assertThat(providerCalls.get()).isEqualTo(1);
    }
}
