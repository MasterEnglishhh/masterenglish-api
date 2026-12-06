package com.masterenglish.api.infrastructure.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** A small OpenAI-compatible HTTP adapter. It never logs prompt or provider response bodies. */
public final class OpenAiCompatibleAiGeneration implements AiGeneration {
    private static final String PROMPT_VERSION_FIELD = "promptVersion";
    private final AiProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient client;

    public OpenAiCompatibleAiGeneration(
            AiProperties properties, ObjectMapper objectMapper, HttpClient client) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.client = client;
    }

    @Override
    public boolean available() {
        return properties.isOpenAiCompatible();
    }

    @Override
    public Result generate(JsonNode context, String intent, UUID correlationId) {
        return prepare(context, intent, correlationId).send();
    }

    @Override
    public Prepared prepare(JsonNode context, String intent, UUID correlationId) {
        if (!available()) {
            throw new Failure("AI_DISABLED", false, "AI Tutor provider is unavailable.");
        }
        DeterministicMockAiGeneration.PromptEnvelope envelope =
                DeterministicMockAiGeneration.PromptEnvelope.from(context, intent);
        HttpRequest request = buildRequest(context, correlationId);
        return () -> send(request, envelope.promptVersion());
    }

    private Result send(HttpRequest request, String promptVersion) {
        long deadlineNanos = System.nanoTime() + properties.requestTimeout().toNanos();
        try {
            HttpResponse<InputStream> response =
                    client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                int status = response.statusCode();
                if (status == 429) {
                    throw new Failure(
                            "AI_PROVIDER_RATE_LIMITED", false, "AI provider rate limit exceeded.");
                }
                if (status < 200 || status >= 300) {
                    throw new Failure(
                            status >= 500 ? "AI_PROVIDER_UNAVAILABLE" : "AI_PROVIDER_REJECTED",
                            status >= 500,
                            "AI provider rejected the request.");
                }
                JsonNode payload =
                        objectMapper.readTree(
                                readWithinDeadline(
                                        body, properties.maxResponseBytes(), deadlineNanos));
                if (payload == null || !payload.isObject())
                    throw new Failure("AI_INVALID_OUTPUT", true, "Empty AI provider response.");
                int inputTokens = tokenCount(payload.path("usage"), "prompt_tokens");
                int outputTokens = tokenCount(payload.path("usage"), "completion_tokens");
                JsonNode choice = payload.path("choices").path(0);
                String requestId = nullableText(payload, "id");
                String finishReason = nullableText(choice, "finish_reason");
                JsonNode structured = parseAnswer(choice.path("message").path("content"));
                if (structured == null || !structured.isObject()) {
                    var usage =
                            new Result(
                                    objectMapper.createObjectNode(),
                                    "openai-compatible",
                                    properties.model(),
                                    promptVersion,
                                    inputTokens,
                                    outputTokens,
                                    requestId,
                                    finishReason);
                    throw new Failure(
                            "AI_INVALID_OUTPUT",
                            "AI provider returned invalid structured content.",
                            usage);
                }
                return new Result(
                        structured,
                        "openai-compatible",
                        properties.model(),
                        promptVersion,
                        inputTokens,
                        outputTokens,
                        requestId,
                        finishReason);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new Failure(
                    "AI_PROVIDER_TIMEOUT", true, "AI provider call was interrupted.", exception);
        } catch (java.net.http.HttpTimeoutException exception) {
            throw new Failure(
                    "AI_PROVIDER_TIMEOUT", true, "AI provider call timed out.", exception);
        } catch (JsonProcessingException exception) {
            throw new Failure("AI_INVALID_OUTPUT", true, "AI provider returned malformed JSON.");
        } catch (IOException exception) {
            throw new Failure(
                    "AI_PROVIDER_UNAVAILABLE", true, "AI provider call failed.", exception);
        }
    }

    private JsonNode parseAnswer(JsonNode answer) {
        if (!answer.isTextual()) return null;
        try {
            return objectMapper.readTree(answer.textValue());
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private HttpRequest buildRequest(JsonNode context, UUID correlationId) {
        try {
            ObjectNode payload = objectMapper.createObjectNode();
            payload.put("model", properties.model());
            payload.put("temperature", 0.2);
            payload.put("max_tokens", properties.maxOutputTokens());
            ArrayNode messages = payload.putArray("messages");
            messages.addObject()
                    .put("role", "system")
                    .put("content", context.path("systemInstruction").asText());
            messages.addObject()
                    .put("role", "user")
                    .put(
                            "content",
                            context.path("taskInstruction").asText()
                                    + "\n\nTRUSTED_CONTEXT:\n"
                                    + objectMapper.writeValueAsString(
                                            context.path("trustedContext")));
            ObjectNode responseFormat = payload.putObject("response_format");
            responseFormat.put("type", "json_schema");
            ObjectNode jsonSchema = responseFormat.putObject("json_schema");
            jsonSchema.put("name", "ai_tutor_explanation_v1");
            jsonSchema.put("strict", true);
            jsonSchema.set("schema", AiTutorOutputSchema.jsonSchema(objectMapper));
            byte[] encoded = objectMapper.writeValueAsBytes(payload);
            AiProviderRequestLimits.validate(
                    properties,
                    encoded.length,
                    messages.path(0).path("content").asText(),
                    messages.path(1).path("content").asText(),
                    objectMapper.writeValueAsBytes(responseFormat).length);
            return HttpRequest.newBuilder(resolveChatCompletionsUri())
                    .timeout(properties.requestTimeout())
                    .header("Authorization", "Bearer " + properties.apiKey())
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .header("X-Correlation-ID", correlationId.toString())
                    .POST(HttpRequest.BodyPublishers.ofByteArray(encoded))
                    .build();
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new Failure("AI_CONTEXT_UNAVAILABLE", false, "AI prompt could not be encoded.");
        }
    }

    private URI resolveChatCompletionsUri() {
        String base = properties.baseUrl();
        return URI.create(
                base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions");
    }

    private static int tokenCount(JsonNode usage, String name) {
        JsonNode value = usage.path(name);
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
            throw new Failure("AI_INVALID_OUTPUT", true, "AI provider response has invalid usage.");
        }
        return value.intValue();
    }

    private static String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() && !value.textValue().isBlank()
                ? value.textValue()
                : null;
    }

    private static byte[] readLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (output.size() + read > maxBytes) {
                throw new Failure(
                        "AI_INVALID_OUTPUT", true, "AI provider response exceeded its size limit.");
            }
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    private static byte[] readWithinDeadline(InputStream input, int maxBytes, long deadlineNanos)
            throws IOException {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0) {
            throw new Failure("AI_PROVIDER_TIMEOUT", true, "AI provider response timed out.");
        }
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var read = executor.submit(() -> readLimited(input, maxBytes));
            try {
                return read.get(remainingNanos, TimeUnit.NANOSECONDS);
            } catch (TimeoutException exception) {
                input.close();
                read.cancel(true);
                throw new Failure(
                        "AI_PROVIDER_TIMEOUT", true, "AI provider response timed out.", exception);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new Failure(
                        "AI_PROVIDER_TIMEOUT",
                        true,
                        "AI provider response was interrupted.",
                        exception);
            } catch (ExecutionException exception) {
                Throwable cause = exception.getCause();
                if (cause instanceof Failure failure) {
                    throw failure;
                }
                if (cause instanceof IOException ioException) {
                    throw ioException;
                }
                throw new IOException("Unable to read AI provider response.", cause);
            }
        }
    }
}
