package com.masterenglish.api.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Deterministic local/CI adapter. It never performs a network request. */
public final class DeterministicMockAiGeneration implements AiGeneration {
    private final String model;
    private final ObjectMapper objectMapper;
    private final AiProperties limits;

    public DeterministicMockAiGeneration(String model, ObjectMapper objectMapper) {
        this(model, objectMapper, null);
    }

    public DeterministicMockAiGeneration(
            String model, ObjectMapper objectMapper, AiProperties limits) {
        this.limits = limits;
        this.model = model == null || model.isBlank() ? "deterministic-mock-v1" : model;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public Prepared prepare(JsonNode context, String intent, UUID correlationId) {
        var envelope = PromptEnvelope.from(context, intent);
        if (limits != null) {
            try {
                AiProviderRequestLimits.validate(
                        limits,
                        objectMapper.writeValueAsBytes(context).length,
                        context.path("systemInstruction").asText(),
                        context.path("taskInstruction").asText() + envelope.trustedContext,
                        objectMapper.writeValueAsBytes(AiTutorOutputSchema.jsonSchema(objectMapper))
                                .length);
            } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
                throw new Failure(
                        "AI_CONTEXT_UNAVAILABLE", false, "AI prompt could not be encoded.");
            }
        }
        return () -> generate(context, intent, correlationId);
    }

    @Override
    public Result generate(JsonNode context, String intent, UUID correlationId) {
        PromptEnvelope envelope = PromptEnvelope.from(context, intent);
        ObjectNode answer = objectMapper.createObjectNode();
        answer.put("summary", "Đây là lời giải dựa trên ngữ cảnh câu hỏi đã nộp.");
        answer.put("mistakeAnalysis", envelope.mistakeAnalysis());
        answer.put("correctAnswerReason", "Đáp án chuẩn được xác định bởi kết quả đã nộp.");
        answer.put(
                "verifiedCorrectOptionLabel",
                envelope.trustedContext.path("correctOptionLabel").asText());
        answer.put("learningTip", "Đọc lại quy tắc và đối chiếu từng lựa chọn với ngữ cảnh.");
        answer.putArray("keyConcepts");
        answer.putArray("evidenceReferences");
        answer.putArray("limitations");
        ArrayNode optionAnalysis = answer.putArray("optionAnalysis");
        for (String label : envelope.optionLabels()) {
            optionAnalysis
                    .addObject()
                    .put("label", label)
                    .put("reason", "Đối chiếu với ngữ cảnh đã nộp.");
        }
        return new Result(answer, "mock", model, envelope.promptVersion(), 0, 0);
    }

    static final class PromptEnvelope {
        private final String promptVersion;
        private final JsonNode trustedContext;

        private PromptEnvelope(String promptVersion, JsonNode trustedContext) {
            this.promptVersion = promptVersion;
            this.trustedContext = trustedContext;
        }

        static PromptEnvelope from(JsonNode value, String intent) {
            if (value == null || !value.isObject() || intent == null || intent.isBlank()) {
                throw new Failure("AI_CONTEXT_UNAVAILABLE", false, "AI prompt context is invalid.");
            }
            rejectIdentifierFields(value);
            JsonNode trustedContext = value.path("trustedContext");
            if (!trustedContext.isObject()) {
                throw new Failure(
                        "AI_CONTEXT_UNAVAILABLE", false, "Trusted context is unavailable.");
            }
            String promptVersion = value.path("promptVersion").asText();
            if (promptVersion.isBlank()) {
                throw new Failure(
                        "AI_CONTEXT_UNAVAILABLE", false, "Prompt version is unavailable.");
            }
            return new PromptEnvelope(promptVersion, trustedContext);
        }

        String promptVersion() {
            return promptVersion;
        }

        String mistakeAnalysis() {
            String selected = trustedContext.path("selectedOptionLabel").asText("");
            return selected.isBlank()
                    ? "Bạn chưa chọn phương án cho câu này."
                    : "Hãy đối chiếu lựa chọn " + selected + " với đáp án chuẩn và ngữ cảnh.";
        }

        Iterable<String> optionLabels() {
            java.util.List<String> result = new java.util.ArrayList<>();
            JsonNode options = trustedContext.path("options");
            if (!options.isArray()) {
                return result;
            }
            for (JsonNode option : options) {
                String label = option.path("label").asText().strip();
                if (!label.isBlank()) {
                    result.add(label);
                }
            }
            return result;
        }

        private static void rejectIdentifierFields(JsonNode node) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                String name = field.getKey().toLowerCase(Locale.ROOT);
                if (name.equals("id")
                        || name.endsWith("id")
                        || name.contains("uuid")
                        || name.contains("userid")
                        || name.contains("attempt")
                        || name.contains("snapshot")
                        || name.contains("revision")) {
                    throw new Failure(
                            "AI_CONTEXT_UNAVAILABLE",
                            false,
                            "Provider context contains an identifier.");
                }
            }
            for (JsonNode child : node) {
                if (child.isContainerNode()) {
                    rejectIdentifierFields(child);
                }
            }
        }
    }
}
