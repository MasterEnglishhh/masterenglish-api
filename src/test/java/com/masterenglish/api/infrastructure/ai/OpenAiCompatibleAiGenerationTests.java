package com.masterenglish.api.infrastructure.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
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
        start(
                exchange -> {
                    exchange.sendResponseHeaders(429, -1);
                    exchange.close();
                });

        assertFailure("AI_PROVIDER_REJECTED", false);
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
        AiProperties properties =
                new AiProperties(
                        true,
                        "openai-compatible",
                        "test-model",
                        "test-key",
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                        Duration.ofSeconds(1),
                        timeout,
                        6_000,
                        1_000,
                        65_536,
                        false);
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
