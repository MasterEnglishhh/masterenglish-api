package com.masterenglish.api.modules.aitutor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** Builds a versioned, minimized provider envelope from Results-owned trusted context. */
@Component
public class AiPromptBuilder {
    public static final String PROMPT_VERSION = "aitutor-v1";
    private static final Set<String> INTENTS =
            Set.of("EXPLAIN_MISTAKE", "EXPLAIN_CORRECT", "EXPLAIN_OPTIONS", "EXPLAIN_CONCEPT");
    private static final Pattern EMAIL =
            Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");
    private static final Pattern UUID =
            Pattern.compile(
                    "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\b");
    private static final Pattern CREDENTIAL =
            Pattern.compile(
                    "(?i)(?:bearer\\s+|sk-[a-z0-9_-]{16,}|api[_ -]?key\\s*[:=]|authorization\\s*[:=]|eyJ[a-z0-9_-]{10,}\\.)");
    private final ObjectMapper objectMapper;
    private final AiProperties properties;

    public AiPromptBuilder(ObjectMapper objectMapper, AiProperties properties) {
        this.objectMapper = objectMapper;
        this.properties = properties;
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
        rejectIdentifierFields(trustedContext);
        rejectSensitiveText(trustedContext);
        String template = templateFor(trustedContext);
        ObjectNode envelope = objectMapper.createObjectNode();
        envelope.put("promptVersion", PROMPT_VERSION);
        envelope.put("systemInstruction", read("prompts/aitutor/system-v1.txt"));
        envelope.put(
                "taskInstruction",
                read(template)
                        + questionKindInstruction(trustedContext.path("questionKind").asText())
                        + "\nMục đích yêu cầu: "
                        + intent
                        + ". Trả lời bằng tiếng Việt theo JSON Schema đã cung cấp.");
        envelope.set("trustedContext", trustedContext.deepCopy());
        try {
            long maxBytes = properties.maxInputTokens();
            if (objectMapper.writeValueAsBytes(envelope).length > maxBytes) {
                throw new AiGeneration.Failure(
                        "AI_CONTEXT_UNAVAILABLE",
                        false,
                        "Trusted context exceeds the AI input limit.");
            }
        } catch (java.io.IOException exception) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE",
                    false,
                    "Trusted context could not be encoded.",
                    exception);
        }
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

    private static void rejectIdentifierFields(JsonNode node) {
        if (node.isObject()) {
            var fields = node.fields();
            while (fields.hasNext()) {
                var field = fields.next();
                String name = field.getKey().toLowerCase(Locale.ROOT);
                if (name.equals("id")
                        || name.endsWith("id")
                        || name.contains("uuid")
                        || name.contains("userid")
                        || name.contains("attempt")
                        || name.contains("snapshot")
                        || name.contains("revision")) {
                    throw new AiGeneration.Failure(
                            "AI_CONTEXT_UNAVAILABLE",
                            false,
                            "Trusted context contains an identifier that cannot leave the server.");
                }
                rejectIdentifierFields(field.getValue());
            }
        } else if (node.isArray()) {
            node.forEach(AiPromptBuilder::rejectIdentifierFields);
        }
    }

    private static void rejectSensitiveText(JsonNode node) {
        if (node.isTextual()) {
            String value = node.textValue();
            if (EMAIL.matcher(value).find()
                    || UUID.matcher(value).find()
                    || CREDENTIAL.matcher(value).find()) {
                throw new AiGeneration.Failure(
                        "AI_CONTEXT_UNAVAILABLE",
                        false,
                        "Trusted context contains text that cannot be sent to an AI provider.");
            }
            return;
        }
        if (node.isContainerNode()) {
            node.forEach(AiPromptBuilder::rejectSensitiveText);
        }
    }
}
