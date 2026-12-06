package com.masterenglish.api.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import com.masterenglish.api.modules.aitutor.service.impl.AiPromptBuilder;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OpenAiCompatibleAiGenerationTests {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void providerFiveHundredIsUncertainBecauseItMayHaveExecuted() throws Exception {
        start(
                exchange -> {
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                });

        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1))
                                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOf(AiGeneration.Failure.class)
                .satisfies(
                        error -> {
                            AiGeneration.Failure failure = (AiGeneration.Failure) error;
                            assertThat(failure.code()).isEqualTo("AI_PROVIDER_UNAVAILABLE");
                            assertThat(failure.uncertain()).isTrue();
                        });
    }

    @Test
    void readsSuccessfulProviderMetadata() throws Exception {
        startJson(
                200,
                """
                {"id":"provider-request-1","choices":[{"finish_reason":"stop","message":{"content":"{}"}}],"usage":{"prompt_tokens":12,"completion_tokens":34}}
                """);

        AiGeneration.Result result =
                provider(Duration.ofSeconds(1))
                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID());

        assertThat(result.providerRequestId()).isEqualTo("provider-request-1");
        assertThat(result.finishReason()).isEqualTo("stop");
        assertThat(result.inputTokens()).isEqualTo(12);
        assertThat(result.outputTokens()).isEqualTo(34);
        assertThat(result.answer().isObject()).isTrue();
    }

    @Test
    void rateLimitIsRejectedWithoutAnUncertainCharge() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        start(
                exchange -> {
                    requests.incrementAndGet();
                    byte[] body =
                            """
                            {"error":{"code":429,"message":"Resource has been exhausted","status":"RESOURCE_EXHAUSTED"}}
                            """
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Retry-After", "60");
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(429, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });

        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1))
                                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        AiGeneration.Failure.class,
                        failure -> {
                            assertThat(failure.code()).isEqualTo("AI_PROVIDER_RATE_LIMITED");
                            assertThat(failure.code())
                                    .isNotIn("AI_PROVIDER_REJECTED", "AI_PROVIDER_UNAVAILABLE");
                            assertThat(failure.uncertain()).isFalse();
                            assertThat(failure.measuredUsage()).isNull();
                            assertThat(failure.getMessage())
                                    .doesNotContain("RESOURCE_EXHAUSTED", "Retry-After");
                        });
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void nonRateLimitClientErrorRemainsProviderRejectedWithoutRetry() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        start(
                exchange -> {
                    requests.incrementAndGet();
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                });

        assertFailure("AI_PROVIDER_REJECTED", false);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void malformedJsonAndUnknownUsageAreUncertainInvalidOutputs() throws Exception {
        startJson(200, "not-json");
        assertFailure("AI_INVALID_OUTPUT", true);
        stopServer();
        server = null;

        startJson(
                200,
                """
                {"choices":[{"finish_reason":"stop","message":{"content":"{}"}}],"usage":{"prompt_tokens":"unknown","completion_tokens":34}}
                """);
        assertFailure("AI_INVALID_OUTPUT", true);
    }

    @Test
    void redirectIsRejectedAndIsNotFollowed() throws Exception {
        start(
                exchange -> {
                    exchange.getResponseHeaders().set("Location", "http://127.0.0.1/elsewhere");
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });

        assertFailure("AI_PROVIDER_REJECTED", false);
    }

    @Test
    void timesOutWhenTheResponseBodyStallsAfterHeaders() throws Exception {
        start(
                exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    try {
                        Thread.sleep(500);
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                    exchange.getResponseBody()
                            .write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    exchange.close();
                });

        long started = System.nanoTime();
        assertThatThrownBy(
                        () ->
                                provider(Duration.ofMillis(100))
                                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOf(AiGeneration.Failure.class)
                .satisfies(
                        error -> {
                            AiGeneration.Failure failure = (AiGeneration.Failure) error;
                            assertThat(failure.code()).isEqualTo("AI_PROVIDER_TIMEOUT");
                            assertThat(failure.uncertain()).isTrue();
                        });
        assertThat(Duration.ofNanos(System.nanoTime() - started))
                .isLessThan(Duration.ofMillis(450));
    }

    @Test
    void preparesTheSanitizedWirePayloadOnceBeforeSending() throws Exception {
        var body = new java.util.concurrent.atomic.AtomicReference<String>();
        start(
                exchange -> {
                    body.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    java.nio.charset.StandardCharsets.UTF_8));
                    byte[] reply =
                            """
                    {"choices":[{"message":{"content":"{}"}}],"usage":{"prompt_tokens":10,"completion_tokens":20}}
                    """
                                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, reply.length);
                    exchange.getResponseBody().write(reply);
                    exchange.close();
                });
        var json = new ObjectMapper();
        var trusted = json.createObjectNode();
        trusted.put("category", "TOEIC");
        trusted.put("partNumber", 7);
        trusted.put("prompt", "Who sent the memo?");
        trusted.putArray("groupMaterials")
                .addObject()
                .put("materialKey", "memo")
                .putObject("body")
                .put(
                        "text",
                        "From: author@example.test\nTo: reader@example.test\n"
                                + "The new opening hours will be posted on Monday. ".repeat(25));
        trusted.put("canonicalExplanation", "The sender is author@example.test.");
        var raw =
                (com.fasterxml.jackson.databind.node.ObjectNode)
                        new AiPromptBuilder(json).build(trusted, "EXPLAIN_MISTAKE", "vi");
        var prepared =
                provider(Duration.ofSeconds(2), 6000, 32768)
                        .prepare(raw, "EXPLAIN_MISTAKE", UUID.randomUUID());
        assertThat(body.get()).isNull();
        raw.put("systemInstruction", "MUTATED_AFTER_PREFLIGHT");
        prepared.send();
        var sent = json.readTree(body.get());
        assertThat(sent.at("/messages/1/content").asText())
                .contains("From: [email-1]", "To: [email-2]");
        assertThat(body.get())
                .doesNotContain(
                        "author@example.test", "reader@example.test", "MUTATED_AFTER_PREFLIGHT");
        assertThat(sent.at("/response_format/json_schema/schema").isObject()).isTrue();
    }

    @Test
    void rejectsRequestBytesAndEstimatedTokensIndependentlyWithoutNetwork() throws Exception {
        var requests = new java.util.concurrent.atomic.AtomicInteger();
        start(
                exchange -> {
                    requests.incrementAndGet();
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                });
        var context = envelope();
        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1), 6000, 1024)
                                        .prepare(context, "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("byte limit");
        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1), 100, 32768)
                                        .prepare(context, "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("token budget");
        assertThat(requests.get()).isZero();
    }

    @Test
    void keepsMeasuredUsageWhenStructuredAnswerIsMalformed() throws Exception {
        startJson(
                200,
                """
            {"choices":[{"message":{"content":"not-json"}}],"usage":{"prompt_tokens":12,"completion_tokens":34}}
            """);
        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1))
                                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOfSatisfying(
                        AiGeneration.Failure.class,
                        failure -> {
                            assertThat(failure.uncertain()).isFalse();
                            assertThat(failure.measuredUsage().inputTokens()).isEqualTo(12);
                            assertThat(failure.measuredUsage().outputTokens()).isEqualTo(34);
                        });
    }

    private void start(com.sun.net.httpserver.HttpHandler handler) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", handler);
        server.start();
    }

    private void startJson(int status, String payload) throws Exception {
        start(
                exchange -> {
                    byte[] body = payload.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
    }

    private void assertFailure(String code, boolean uncertain) {
        assertThatThrownBy(
                        () ->
                                provider(Duration.ofSeconds(1))
                                        .generate(envelope(), "EXPLAIN_MISTAKE", UUID.randomUUID()))
                .isInstanceOf(AiGeneration.Failure.class)
                .satisfies(
                        error -> {
                            AiGeneration.Failure failure = (AiGeneration.Failure) error;
                            assertThat(failure.code()).isEqualTo(code);
                            assertThat(failure.uncertain()).isEqualTo(uncertain);
                        });
    }

    private OpenAiCompatibleAiGeneration provider(Duration timeout) {
        return provider(timeout, 6000, 32768);
    }

    private OpenAiCompatibleAiGeneration provider(
            Duration timeout, int inputTokens, int requestBytes) {
        AiProperties properties =
                new AiProperties(
                        true,
                        "openai-compatible",
                        "test-model",
                        "test-key",
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                        Duration.ofSeconds(1),
                        timeout,
                        inputTokens,
                        1_000,
                        65_536,
                        false,
                        requestBytes,
                        8,
                        10,
                        20,
                        "fixture");
        return new OpenAiCompatibleAiGeneration(
                properties,
                new ObjectMapper(),
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build());
    }

    private com.fasterxml.jackson.databind.JsonNode envelope() throws Exception {
        return new ObjectMapper()
                .readTree(
                        """
                        {
                          "promptVersion":"test-v1",
                          "systemInstruction":"system",
                          "taskInstruction":"task",
                          "trustedContext":{"options":[],"selectedOptionLabel":null}
                        }
                        """);
    }
}
