package com.masterenglish.api.modules.aitutor.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import com.masterenglish.api.infrastructure.ai.DeterministicMockAiGeneration;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AiPromptAndOutputTests {
    private final ObjectMapper json = new ObjectMapper();
    private final AiPromptBuilder promptBuilder = new AiPromptBuilder(json, properties());
    private final AiOutputValidator validator = new AiOutputValidator();

    @Test
    void buildsAProviderEnvelopeWithoutPersistenceIdentifiers() throws Exception {
        JsonNode context = context();

        JsonNode envelope = promptBuilder.build(context, "EXPLAIN_MISTAKE", "vi");

        assertThat(envelope.path("promptVersion").asText()).isEqualTo("aitutor-v1");
        assertThat(envelope.path("trustedContext").path("prompt").asText())
                .isEqualTo("Choose the best answer.");
        assertThat(envelope.toString()).doesNotContain("attemptId");
        assertThat(envelope.toString()).doesNotContain("snapshotId");
    }

    @Test
    void selectsReadingAndInsertionInstructionsFromTheSealedContext() throws Exception {
        var reading = (com.fasterxml.jackson.databind.node.ObjectNode) context();
        reading.put("category", "TOEIC");
        reading.put("partNumber", 7);
        reading.put("questionKind", "INSERTION_POSITION");
        assertThat(
                        promptBuilder
                                .build(reading, "EXPLAIN_OPTIONS", "vi")
                                .path("taskInstruction")
                                .asText())
                .contains("Part 7", "Đối chiếu câu cần chèn");
    }

    @Test
    void rejectsIdentifierThatCouldLeakToAProvider() throws Exception {
        JsonNode context = context();
        ((com.fasterxml.jackson.databind.node.ObjectNode) context)
                .put("attemptId", UUID.randomUUID().toString());

        assertThatThrownBy(() -> promptBuilder.build(context, "EXPLAIN_MISTAKE", "vi"))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("identifier");
    }

    @Test
    void rejectsEmailAndCredentialLikeTextBeforeTheProviderCall() throws Exception {
        JsonNode emailContext = context();
        ((com.fasterxml.jackson.databind.node.ObjectNode) emailContext)
                .put("prompt", "Contact learner@example.test for help.");
        assertThatThrownBy(() -> promptBuilder.build(emailContext, "EXPLAIN_MISTAKE", "vi"))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("cannot be sent");

        JsonNode credentialContext = context();
        ((com.fasterxml.jackson.databind.node.ObjectNode) credentialContext)
                .put("prompt", "Authorization: Bearer sk-abcdefghijklmnopqrstuv");
        assertThatThrownBy(() -> promptBuilder.build(credentialContext, "EXPLAIN_MISTAKE", "vi"))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("cannot be sent");
    }

    @Test
    void deterministicMockProducesAnOutputAcceptedByServerValidator() throws Exception {
        JsonNode context = context();
        JsonNode envelope = promptBuilder.build(context, "EXPLAIN_MISTAKE", "vi");
        AiGeneration.Result result =
                new DeterministicMockAiGeneration("test-mock", json)
                        .generate(envelope, "EXPLAIN_MISTAKE", UUID.randomUUID());

        JsonNode validated = validator.validate(result.answer(), context);

        assertThat(validated.path("optionAnalysis")).hasSize(2);
        assertThat(result.provider()).isEqualTo("mock");
    }

    @Test
    void rejectsEvidenceFabricatedByTheProvider() throws Exception {
        JsonNode answer = validAnswer();
        ((com.fasterxml.jackson.databind.node.ArrayNode) answer.path("evidenceReferences"))
                .addObject()
                .put("materialKey", "unknown")
                .put("anchor", "1");

        assertThatThrownBy(() -> validator.validate(answer, context()))
                .isInstanceOf(AiGeneration.Failure.class)
                .hasMessageContaining("Evidence reference");
    }

    @Test
    void stripsInternalAnswerConsistencyProofBeforeThePublicResponseIsSaved() throws Exception {
        JsonNode validated = validator.validate(validAnswer(), context());

        assertThat(validated.has("verifiedCorrectOptionLabel")).isFalse();
    }

    private JsonNode context() throws Exception {
        return json.readTree(
                """
                {
                  "schemaVersion": 1,
                  "category": "GRAMMAR",
                  "partNumber": null,
                  "questionKind": "MULTIPLE_CHOICE",
                  "prompt": "Choose the best answer.",
                  "blankKey": null,
                  "insertSentence": null,
                  "options": [{"label":"A","body":"is"},{"label":"B","body":"are"}],
                  "selectedOptionLabel": "B",
                  "answerOutcome": "INCORRECT",
                  "correctOptionLabel": "A",
                  "canonicalExplanation": "Subject agreement.",
                  "evidence": [{"materialKey":"question","anchor":"line-1"}],
                  "promptTranscript": null,
                  "optionTranscripts": [],
                  "questionMaterials": [],
                  "groupMaterials": [],
                  "contextLimitations": []
                }
                """);
    }

    @Test
    void rejectsExternalLinksAndExplicitAnswerContradictions() throws Exception {
        for (String summary :
                java.util.List.of("Xem https://example.org/lesson", "Đáp án đúng là B.")) {
            var answer = (com.fasterxml.jackson.databind.node.ObjectNode) validAnswer();
            answer.put("summary", summary);
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> validator.validate(answer, context()))
                    .isInstanceOf(AiGeneration.Failure.class);
        }
    }

    private JsonNode validAnswer() throws Exception {
        return json.readTree(
                """
                {
                  "summary":"Tóm tắt.",
                  "mistakeAnalysis":"Bạn chọn B.",
                  "correctAnswerReason":"A hòa hợp chủ ngữ.",
                  "verifiedCorrectOptionLabel":"A",
                  "optionAnalysis":[
                    {"label":"A","reason":"Đúng."},
                    {"label":"B","reason":"Sai."}
                  ],
                  "keyConcepts":[],
                  "evidenceReferences":[],
                  "learningTip":"Ôn hòa hợp chủ ngữ.",
                  "limitations":[]
                }
                """);
    }

    private static AiProperties properties() {
        return new AiProperties(
                false,
                "",
                "",
                "",
                "",
                Duration.ofSeconds(3),
                Duration.ofSeconds(15),
                6_000,
                1_000,
                65_536,
                false);
    }
}
