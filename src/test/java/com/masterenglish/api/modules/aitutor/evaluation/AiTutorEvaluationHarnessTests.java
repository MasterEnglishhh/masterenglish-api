package com.masterenglish.api.modules.aitutor.evaluation;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import com.masterenglish.api.infrastructure.ai.DeterministicMockAiGeneration;
import com.masterenglish.api.modules.aitutor.service.impl.AiOutputValidator;
import com.masterenglish.api.modules.aitutor.service.impl.AiPromptBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Offline structural evaluation using synthetic data and the deterministic mock provider. */
class AiTutorEvaluationHarnessTests {
    private static final String DATASET_VERSION = "synthetic-v1";
    private final ObjectMapper json = new ObjectMapper();
    private final AiPromptBuilder prompts = new AiPromptBuilder(json, properties());
    private final AiOutputValidator validator = new AiOutputValidator();
    private final AiGeneration generator =
            new DeterministicMockAiGeneration("evaluation-mock-v1", json);

    @Test
    void evaluatesThreeFixturesAcrossA_B_CAndWritesAReadableOfflineReport() throws Exception {
        List<Measurement> measurements = new ArrayList<>();
        for (Fixture fixture : fixtures()) {
            for (Variant variant : Variant.values()) {
                measurements.add(run(fixture, variant));
            }
        }

        assertThat(measurements).hasSize(9);
        assertThat(measurements).allSatisfy(item -> assertThat(item.jsonObject()).isTrue());
        assertThat(measurements).allSatisfy(item -> assertThat(item.groundedLabels()).isTrue());
        assertThat(measurements)
                .filteredOn(Measurement::canVerifyAnswerConsistency)
                .allSatisfy(item -> assertThat(item.answerConsistent()).isTrue());
        assertThat(measurements)
                .filteredOn(item -> item.variant() == Variant.C)
                .allSatisfy(item -> assertThat(item.validatorAccepted()).isTrue());

        writeReport(measurements);
    }

    private Measurement run(Fixture fixture, Variant variant) {
        JsonNode context = variant.context(json, fixture.context());
        long started = System.nanoTime();
        JsonNode prompt = prompts.build(context, "EXPLAIN_MISTAKE", "vi");
        AiGeneration.Result result =
                generator.generate(prompt, "EXPLAIN_MISTAKE", UUID.randomUUID());
        long latencyMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
        boolean answerConsistent =
                fixture.context()
                        .path("correctOptionLabel")
                        .asText()
                        .equals(result.answer().path("verifiedCorrectOptionLabel").asText());
        boolean validatorAccepted = false;
        if (variant.canVerifyAnswerConsistency()) {
            try {
                validator.validate(result.answer(), fixture.context());
                validatorAccepted = true;
            } catch (AiGeneration.Failure ignored) {
                // The assertions below expose a structural regression without hiding its variant.
            }
        }
        return new Measurement(
                fixture.name(),
                variant,
                result.answer().isObject(),
                variant.canVerifyAnswerConsistency(),
                answerConsistent,
                labelsGrounded(result.answer(), fixture.context()),
                validatorAccepted,
                latencyMs,
                result.inputTokens(),
                result.outputTokens(),
                0L);
    }

    private static boolean labelsGrounded(JsonNode answer, JsonNode completeContext) {
        var labels = new java.util.HashSet<String>();
        completeContext
                .path("options")
                .forEach(option -> labels.add(option.path("label").asText()));
        for (JsonNode option : answer.path("optionAnalysis")) {
            if (!labels.contains(option.path("label").asText())) {
                return false;
            }
        }
        return true;
    }

    private List<Fixture> fixtures() {
        return List.of(
                fixture(
                        "grammar-subject-agreement",
                        "GRAMMAR",
                        null,
                        "The students ___ ready.",
                        "is",
                        "are",
                        "The plural subject students takes are."),
                fixture(
                        "toeic-part-2",
                        "TOEIC",
                        2,
                        "When will the report be ready?",
                        "The sales report.",
                        "By noon tomorrow.",
                        "The question asks for a time."),
                fixture(
                        "toeic-part-7",
                        "TOEIC",
                        7,
                        "What is the purpose of the notice?",
                        "To announce a sale.",
                        "To announce a closure.",
                        "The notice says the library will close for repairs."));
    }

    private Fixture fixture(
            String name,
            String category,
            Integer partNumber,
            String question,
            String distractor,
            String correct,
            String explanation) {
        ObjectNode context = json.createObjectNode();
        context.put("schemaVersion", 1);
        context.put("category", category);
        if (partNumber == null) {
            context.putNull("partNumber");
        } else {
            context.put("partNumber", partNumber);
        }
        context.put("questionKind", "MULTIPLE_CHOICE");
        context.put("prompt", question);
        context.putNull("blankKey");
        context.putNull("insertSentence");
        var options = context.putArray("options");
        options.addObject().put("label", "A").put("body", distractor);
        options.addObject().put("label", "B").put("body", correct);
        context.put("selectedOptionLabel", "A");
        context.put("answerOutcome", "INCORRECT");
        context.put("correctOptionLabel", "B");
        context.put("canonicalExplanation", explanation);
        context.putArray("evidence");
        context.putNull("promptTranscript");
        context.putArray("optionTranscripts");
        context.putArray("questionMaterials");
        context.putArray("groupMaterials");
        context.putArray("contextLimitations");
        if (Integer.valueOf(2).equals(partNumber)) {
            context.put("promptTranscript", question);
            context.withArray("optionTranscripts")
                    .addObject()
                    .put("label", "B")
                    .put("text", correct);
        }
        if (Integer.valueOf(7).equals(partNumber)) {
            context.withArray("groupMaterials")
                    .addObject()
                    .put("materialKey", "notice")
                    .put("type", "RICH_TEXT")
                    .put("text", "The library will close on Monday for repairs.");
            context.withArray("evidence")
                    .addObject()
                    .put("materialKey", "notice")
                    .put("anchor", "sentence-1");
        }
        return new Fixture(name, context);
    }

    private void writeReport(List<Measurement> measurements) throws IOException {
        Path report = Path.of("build", "reports", "aitutor", "evaluation-v1.md");
        Files.createDirectories(report.getParent());
        StringBuilder output = new StringBuilder();
        output.append("# Kết quả đánh giá offline M07 v1\n\n")
                .append("Dataset: ")
                .append(DATASET_VERSION)
                .append(". Model: evaluation-mock-v1. Prompt: ")
                .append(AiPromptBuilder.PROMPT_VERSION)
                .append(".\n\n")
                .append(
                        "| Fixture | Biến thể | JSON | Kiểm tra đáp án | Nhất quán | Nhãn có căn cứ | Validator | Latency ms | Input | Output | Cost micros |\n")
                .append(
                        "| --- | --- | --- | --- | --- | --- | --- | ---: | ---: | ---: | ---: |\n");
        for (Measurement item : measurements) {
            output.append("| ")
                    .append(item.fixture())
                    .append(" | ")
                    .append(item.variant())
                    .append(" | ")
                    .append(mark(item.jsonObject()))
                    .append(" | ")
                    .append(item.canVerifyAnswerConsistency() ? "có" : "thiếu đáp án chuẩn")
                    .append(" | ")
                    .append(item.canVerifyAnswerConsistency() ? mark(item.answerConsistent()) : "—")
                    .append(" | ")
                    .append(mark(item.groundedLabels()))
                    .append(" | ")
                    .append(
                            item.canVerifyAnswerConsistency()
                                    ? mark(item.validatorAccepted())
                                    : "—")
                    .append(" | ")
                    .append(item.latencyMs())
                    .append(" | ")
                    .append(item.inputTokens())
                    .append(" | ")
                    .append(item.outputTokens())
                    .append(" | ")
                    .append(item.costMicros())
                    .append(" |\n");
        }
        output.append(
                        "\nA chỉ có câu hỏi và lựa chọn nên không xác minh được đáp án chuẩn. B và C có đáp án chuẩn. ")
                .append(
                        "Validator đối chiếu B và C với snapshot đầy đủ. Token và chi phí bằng 0 do mock. ")
                .append(
                        "Rubric đánh giá con người cho groundedness, độ đúng kiến thức tiếng Anh và chất lượng giải thích chưa đo với provider thật.\n");
        Files.writeString(report, output, StandardCharsets.UTF_8);
    }

    private static String mark(boolean value) {
        return value ? "đạt" : "không đạt";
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

    private record Fixture(String name, JsonNode context) {}

    private record Measurement(
            String fixture,
            Variant variant,
            boolean jsonObject,
            boolean canVerifyAnswerConsistency,
            boolean answerConsistent,
            boolean groundedLabels,
            boolean validatorAccepted,
            long latencyMs,
            int inputTokens,
            int outputTokens,
            long costMicros) {}

    private enum Variant {
        A(false),
        B(true),
        C(true);
        private final boolean canVerifyAnswerConsistency;

        Variant(boolean canVerifyAnswerConsistency) {
            this.canVerifyAnswerConsistency = canVerifyAnswerConsistency;
        }

        boolean canVerifyAnswerConsistency() {
            return canVerifyAnswerConsistency;
        }

        JsonNode context(ObjectMapper json, JsonNode complete) {
            ObjectNode result = json.createObjectNode();
            result.put("schemaVersion", 1);
            result.put("category", complete.path("category").asText());
            result.set("partNumber", complete.path("partNumber").deepCopy());
            result.put("questionKind", complete.path("questionKind").asText());
            result.put("prompt", complete.path("prompt").asText());
            result.set("options", complete.path("options").deepCopy());
            if (this != A)
                result.put("correctOptionLabel", complete.path("correctOptionLabel").asText());
            if (this == C)
                complete.fields()
                        .forEachRemaining(
                                field -> result.set(field.getKey(), field.getValue().deepCopy()));
            return result;
        }
    }
}
