package com.masterenglish.api.modules.aitutor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.ai.AiGeneration;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Validates provider JSON against fields that can be checked from trusted context. */
@Component
public class AiOutputValidator {
    private static final Set<String> ROOT_FIELDS =
            Set.of(
                    "summary",
                    "mistakeAnalysis",
                    "correctAnswerReason",
                    "optionAnalysis",
                    "keyConcepts",
                    "evidenceReferences",
                    "learningTip",
                    "limitations",
                    "verifiedCorrectOptionLabel");

    public JsonNode validate(JsonNode answer, JsonNode trustedContext) {
        if (answer == null || !answer.isObject()) {
            throw invalid("AI answer must be a JSON object.");
        }
        if (trustedContext == null || !trustedContext.isObject()) {
            throw invalid("Trusted context is unavailable for validation.");
        }
        allowedFields(answer, ROOT_FIELDS, "AI answer");
        text(answer, "summary", 1200);
        text(answer, "mistakeAnalysis", 2000);
        text(answer, "correctAnswerReason", 2000);
        text(answer, "learningTip", 1200);
        verifyCorrectOption(answer, trustedContext);
        validateTextContent(answer, trustedContext.path("correctOptionLabel").asText());
        options(answer.path("optionAnalysis"), trustedContext);
        concepts(answer.path("keyConcepts"));
        evidence(answer.path("evidenceReferences"), trustedContext);
        strings(answer.path("limitations"), 8, 300, "limitations");
        addContextLimitations(answer, trustedContext);
        ((com.fasterxml.jackson.databind.node.ObjectNode) answer)
                .remove("verifiedCorrectOptionLabel");
        return answer.deepCopy();
    }

    private static final java.util.regex.Pattern EXTERNAL_REFERENCE =
            java.util.regex.Pattern.compile(
                    "(?i)(?:https?://|javascript:|<\\s*(?:script|iframe|a|img)\\b|\\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b)");
    private static final java.util.regex.Pattern ANSWER_CLAIM =
            java.util.regex.Pattern.compile(
                    "(?iu)(?:^|[.!?]\\s+)(?:đáp án (?:đúng|chuẩn) (?:là|:)\\s*|the correct answer is\\s+)([A-D])\\b");

    private static void validateTextContent(JsonNode node, String correct) {
        if (node.isTextual()) {
            String value = node.textValue().strip();
            if (EXTERNAL_REFERENCE.matcher(value).find()
                    || AiContextSanitizer.containsSensitiveOutput(value))
                throw invalid("Unsupported external reference in answer.");
            var claim = ANSWER_CLAIM.matcher(value);
            while (claim.find()) {
                if (!correct.equalsIgnoreCase(claim.group(1)))
                    throw invalid("Answer text contradicts the sealed option.");
            }
        } else if (node.isContainerNode()) {
            node.forEach(child -> validateTextContent(child, correct));
        }
    }

    private static void verifyCorrectOption(JsonNode answer, JsonNode trustedContext) {
        String expected = trustedContext.path("correctOptionLabel").asText().strip();
        String actual = text(answer, "verifiedCorrectOptionLabel", 20);
        if (expected.isEmpty() || !expected.equals(actual)) {
            throw invalid("AI answer conflicts with the sealed correct option.");
        }
    }

    private static void options(JsonNode node, JsonNode trustedContext) {
        if (!node.isArray() || node.size() > 8) {
            throw invalid("optionAnalysis must contain at most eight entries.");
        }
        Set<String> allowedLabels = new HashSet<>();
        for (JsonNode option : trustedContext.path("options")) {
            String label = option.path("label").asText().strip();
            if (!label.isEmpty()) {
                allowedLabels.add(label);
            }
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode option : node) {
            if (!option.isObject()) {
                throw invalid("Each option analysis must be an object.");
            }
            allowedFields(option, Set.of("label", "reason"), "option analysis");
            String label = text(option, "label", 20);
            text(option, "reason", 1200);
            if (!allowedLabels.contains(label) || !seen.add(label)) {
                throw invalid("Option analysis refers to an unknown or duplicate label.");
            }
        }
    }

    private static void concepts(JsonNode node) {
        if (!node.isArray() || node.size() > 6) {
            throw invalid("keyConcepts must contain at most six entries.");
        }
        for (JsonNode concept : node) {
            if (!concept.isObject()) {
                throw invalid("Each key concept must be an object.");
            }
            allowedFields(concept, Set.of("name", "explanation", "example"), "key concept");
            text(concept, "name", 120);
            text(concept, "explanation", 800);
            JsonNode example = concept.get("example");
            if (example == null
                    || (!example.isNull()
                            && (!example.isTextual() || example.asText().length() > 300))) {
                throw invalid("Key concept example is invalid.");
            }
        }
    }

    private static void evidence(JsonNode node, JsonNode trustedContext) {
        if (!node.isArray() || node.size() > 8) {
            throw invalid("evidenceReferences must contain at most eight entries.");
        }
        Set<String> allowed = new HashSet<>();
        for (JsonNode evidence : trustedContext.path("evidence")) {
            String materialKey = evidence.path("materialKey").asText().strip();
            String anchor = evidence.path("anchor").asText("").strip();
            if (!materialKey.isEmpty()) {
                allowed.add(reference(materialKey, anchor));
            }
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode evidence : node) {
            if (!evidence.isObject()) {
                throw invalid("Evidence references must be objects.");
            }
            allowedFields(evidence, Set.of("materialKey", "anchor"), "evidence reference");
            String materialKey = text(evidence, "materialKey", 120);
            JsonNode anchorNode = evidence.get("anchor");
            if (anchorNode == null
                    || (!anchorNode.isNull()
                            && (!anchorNode.isTextual() || anchorNode.asText().length() > 120))) {
                throw invalid("Evidence reference anchor is invalid.");
            }
            String value =
                    reference(
                            materialKey,
                            anchorNode == null || anchorNode.isNull()
                                    ? ""
                                    : anchorNode.asText().strip());
            if (!allowed.contains(value) || !seen.add(value)) {
                throw invalid("Evidence reference is not present in trusted context.");
            }
        }
    }

    private static void addContextLimitations(JsonNode answer, JsonNode trustedContext) {
        var limitations =
                (com.fasterxml.jackson.databind.node.ArrayNode) answer.path("limitations");
        Set<String> seen = new HashSet<>();
        limitations.forEach(value -> seen.add(value.asText()));
        for (JsonNode limitation : trustedContext.path("contextLimitations")) {
            if (limitation.isTextual()
                    && !limitation.asText().isBlank()
                    && limitation.asText().length() <= 300
                    && seen.add(limitation.asText())) {
                limitations.add(limitation.asText());
            }
        }
    }

    private static String reference(String materialKey, String anchor) {
        return anchor.isEmpty() ? materialKey : materialKey + "#" + anchor;
    }

    private static void strings(JsonNode node, int maxItems, int maxLength, String name) {
        if (!node.isArray() || node.size() > maxItems) {
            throw invalid(name + " must be an array with a bounded number of entries.");
        }
        for (JsonNode value : node) {
            if (!value.isTextual()
                    || value.textValue().isBlank()
                    || value.textValue().length() > maxLength) {
                throw invalid(name + " contains invalid text.");
            }
        }
    }

    private static String text(JsonNode object, String name, int maxLength) {
        JsonNode value = object.get(name);
        if (value == null
                || !value.isTextual()
                || value.textValue().isBlank()
                || value.textValue().length() > maxLength) {
            throw invalid(name + " is missing or invalid.");
        }
        return value.textValue().strip();
    }

    private static void allowedFields(JsonNode node, Set<String> allowed, String name) {
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            String field = fields.next().getKey();
            if (!allowed.contains(field)) {
                throw invalid(name + " contains an unsupported field.");
            }
        }
    }

    private static AiGeneration.Failure invalid(String message) {
        return new AiGeneration.Failure("AI_INVALID_OUTPUT", false, message);
    }
}
