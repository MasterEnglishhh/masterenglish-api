package com.masterenglish.api.modules.aitutor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.ai.AiGeneration;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Builds a versioned, minimized provider envelope from Results-owned trusted context. */
@Component
public class AiPromptBuilder {
    public static final String PROMPT_VERSION = "aitutor-v2";
    private static final Set<String> INTENTS =
            Set.of("EXPLAIN_MISTAKE", "EXPLAIN_CORRECT", "EXPLAIN_OPTIONS", "EXPLAIN_CONCEPT");
    private final ObjectMapper objectMapper;

    public AiPromptBuilder(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public JsonNode build(JsonNode trustedContext, String intent, String language) {
        if (trustedContext == null || !trustedContext.isObject()) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE", false, "Trusted context is unavailable.");
        }
        if (!INTENTS.contains(intent)) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE", false, "AI intent is invalid.");
        }
        String normalizedLanguage =
                language == null ? "" : language.strip().toLowerCase(Locale.ROOT);
        if (!"vi".equals(normalizedLanguage)) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE", false, "AI language is unsupported.");
        }
        JsonNode sanitizedContext = AiContextSanitizer.sanitize(trustedContext);
        String template = templateFor(trustedContext);
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("promptVersion", PROMPT_VERSION);
        envelope.put("systemInstruction", read("prompts/aitutor/system-v2.txt"));
        envelope.put(
                "taskInstruction",
                read(template)
                        + questionKindInstruction(trustedContext.path("questionKind").asText())
                        + "\nMục đích yêu cầu: "
                        + intent
                        + ". Trả lời bằng tiếng Việt theo JSON Schema đã cung cấp.");
        envelope.set("trustedContext", sanitizedContext);
        return envelope;
    }

    private static String templateFor(JsonNode context) {
        String category = context.path("category").asText().toUpperCase(Locale.ROOT);
        if ("GRAMMAR".equals(category)) {
            return "prompts/aitutor/grammar-v1.txt";
        }
        if ("VOCABULARY".equals(category)) {
            return "prompts/aitutor/vocabulary-v1.txt";
        }
        Integer part = context.hasNonNull("partNumber") ? context.path("partNumber").asInt() : null;
        if (part != null && part == 1) {
            return "prompts/aitutor/toeic-part1-v1.txt";
        }
        if (part != null && part == 2) {
            return "prompts/aitutor/toeic-part2-v1.txt";
        }
        if (part != null && part >= 3 && part <= 4) {
            return "prompts/aitutor/toeic-listening-v1.txt";
        }
        if (part != null && part == 5) {
            return "prompts/aitutor/toeic-part5-v1.txt";
        }
        return "prompts/aitutor/toeic-reading-v1.txt";
    }

    private static String questionKindInstruction(String kind) {
        return switch (kind) {
            case "GRAPHIC" -> "\nChỉ liên hệ phần chữ hoặc số có sẵn trong bảng hay biểu mẫu.";
            case "INTENT" -> "\nGiải thích ý định của người nói dựa vào các lượt lời trước và sau.";
            case "SENTENCE_INSERTION", "INSERTION_POSITION" ->
                    "\nĐối chiếu câu cần chèn, vị trí tham chiếu và mạch giữa các câu.";
            case "NOT_EXCEPT" ->
                    "\nNêu rõ tiêu chí loại trừ và phân biệt dữ liệu được đề cập với dữ liệu vắng mặt.";
            default -> "";
        };
    }

    private String read(String path) {
        try (var input = new ClassPathResource(path).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException exception) {
            throw new IllegalStateException("Missing AI Tutor prompt template " + path, exception);
        }
    }
}
