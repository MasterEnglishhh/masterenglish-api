package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.PracticeEvents.SealGroup;
import com.masterenglish.api.common.events.PracticeEvents.SealMaterial;
import com.masterenglish.api.common.events.PracticeEvents.SealOption;
import com.masterenglish.api.common.events.PracticeEvents.SealQuestion;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.SealSpoken;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.GroupSnapshotRow;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.OptionRow;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations.QuestionSnapshotRow;
import com.masterenglish.api.modules.results.service.impl.SnapshotBuilder.BuiltSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SnapshotBuilderTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID USER_ID = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    private static final UUID SET_ID = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID REV_ID = UUID.fromString("e5000000-0031-4000-8000-000000000001");
    private static final UUID GROUP_ID = UUID.fromString("e5000000-0020-4000-8000-000000000003");
    private static final UUID Q_ID = UUID.fromString("e5000000-0010-4000-8000-000000000001");
    private static final UUID TOPIC_ID = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final UUID MEDIA_ID = UUID.fromString("e5000000-0002-4000-8000-000000000002");

    @Test
    void labelOnlyBodiesGoToOptionTranscripts() throws Exception {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID opt3 = UUID.fromString("00000000-0000-4000-8000-000000000003");
        SealQuestion p2Question =
                new SealQuestion(
                        Q_ID,
                        REV_ID,
                        1,
                        null,
                        null,
                        "TOEIC",
                        2,
                        "LISTENING_RESPONSE",
                        "PRACTICE",
                        "MCQ",
                        "FIXED",
                        "LABEL_ONLY",
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(
                                new SealMaterial(
                                        "q_audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        1,
                                        MEDIA_ID,
                                        "{\"duration_ms\":5000}")),
                        List.of(
                                new SealOption(opt1, 1, "A", "In the conference room.", "B"),
                                new SealOption(opt2, 2, "B", "At three o'clock.", "B"),
                                new SealOption(opt3, 3, "C", "Yes, I finished it.", "B")),
                        opt2,
                        "Option B answers when.",
                        List.of(),
                        new SealSpoken("A", "When is the meeting?"),
                        null,
                        Set.of(),
                        Set.of());
        SealSource seal =
                new SealSource(SET_ID, REV_ID, "TOEIC", null, null, List.of(), List.of(p2Question));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-26T10:00:00Z"),
                        "PRACTICE",
                        "a".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        assertThat(built.optionRows()).extracting(OptionRow::body).containsOnlyNulls();
        assertThat(built.activeResponse().questions().getFirst().options())
                .extracting(ActiveAttemptResponse.OptionResponse::body)
                .containsOnlyNulls();

        JsonNode answerKey = MAPPER.readTree(built.questionRows().getFirst().keyJson());
        JsonNode transcripts = answerKey.path("option_transcripts");
        assertThat(transcripts.size()).isEqualTo(3);
        assertThat(transcripts.get(0).path("label").asText()).isEqualTo("A");
        assertThat(transcripts.get(0).path("speaker").asText()).isEqualTo("B");
        assertThat(transcripts.get(0).path("text").asText()).isEqualTo("In the conference room.");
        assertThat(transcripts.get(1).path("text").asText()).isEqualTo("At three o'clock.");
        assertThat(answerKey.path("prompt_transcript").path("text").asText())
                .isEqualTo("When is the meeting?");
    }

    @Test
    void questionAfterSubmitMaterialsNeverPublic() throws Exception {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000002");
        UUID opt3 = UUID.fromString("00000000-0000-4000-8000-000000000003");
        SealQuestion p2Question =
                new SealQuestion(
                        Q_ID,
                        REV_ID,
                        1,
                        null,
                        null,
                        "TOEIC",
                        2,
                        "LISTENING_RESPONSE",
                        "PRACTICE",
                        "MCQ",
                        "FIXED",
                        "LABEL_ONLY",
                        null,
                        null,
                        null,
                        List.of(),
                        List.of(
                                new SealMaterial(
                                        "q_audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        1,
                                        MEDIA_ID,
                                        "{\"duration_ms\":5000}"),
                                new SealMaterial(
                                        "q_transcript",
                                        "TRANSCRIPT",
                                        "AFTER_SUBMIT",
                                        2,
                                        null,
                                        "{\"turns\":[{\"speaker\":\"A\",\"text\":\"secret question transcript\"}]}")),
                        List.of(
                                new SealOption(opt1, 1, "A", "In the conference room.", "B"),
                                new SealOption(opt2, 2, "B", "At three o'clock.", "B"),
                                new SealOption(opt3, 3, "C", "Yes, I finished it.", "B")),
                        opt2,
                        "Option B answers when.",
                        List.of(),
                        new SealSpoken("A", "When is the meeting?"),
                        null,
                        Set.of(),
                        Set.of());
        SealSource seal =
                new SealSource(SET_ID, REV_ID, "TOEIC", null, null, List.of(), List.of(p2Question));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-26T10:00:00Z"),
                        "PRACTICE",
                        "a".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        assertThat(built.questionRows().getFirst().questionJson())
                .doesNotContain("secret question transcript");
        assertThat(built.activeResponse().questions().getFirst().materials())
                .extracting(ActiveAttemptResponse.MaterialResponse::materialKey)
                .containsExactly("q_audio");
        assertThat(built.mediaAssetIds()).containsExactly(MEDIA_ID);
    }

    @Test
    void afterSubmitMaterialsOnlyInPrivate() throws Exception {
        SealGroup group =
                new SealGroup(
                        GROUP_ID,
                        REV_ID,
                        1,
                        3,
                        "AUDIO_CONVERSATION",
                        "Questions 1-1 refer to...",
                        1,
                        2,
                        Map.of(),
                        List.of(
                                new SealMaterial(
                                        "audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        1,
                                        MEDIA_ID,
                                        "{\"duration_ms\":10000}"),
                                new SealMaterial(
                                        "transcript",
                                        "TRANSCRIPT",
                                        "AFTER_SUBMIT",
                                        2,
                                        null,
                                        "{\"turns\":[{\"speaker\":\"A\",\"text\":\"secret transcript\"}]}")));
        SealSource seal =
                new SealSource(
                        SET_ID,
                        REV_ID,
                        "TOEIC",
                        null,
                        null,
                        List.of(group),
                        List.of(groupedQuestion(1, GROUP_ID)));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-26T10:00:00Z"),
                        "PRACTICE",
                        "b".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        GroupSnapshotRow groupRow = built.groupRows().getFirst();
        assertThat(groupRow.publicJson()).doesNotContain("secret transcript");
        assertThat(groupRow.publicJson()).doesNotContain("TRANSCRIPT");
        assertThat(groupRow.privateJson()).contains("secret transcript");
        assertThat(built.activeResponse().groups().getFirst().materials())
                .extracting(ActiveAttemptResponse.MaterialResponse::materialKey)
                .containsExactly("audio");
    }

    @Test
    void privateJsonNullWhenEmpty() {
        SealGroup readingGroup =
                new SealGroup(
                        GROUP_ID,
                        REV_ID,
                        1,
                        7,
                        "READING_PASSAGE",
                        "Passage",
                        1,
                        null,
                        Map.of(),
                        List.of(
                                new SealMaterial(
                                        "passage",
                                        "PASSAGE",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"paragraphs\":[{\"index\":1,\"text\":\"Public reading.\"}]}")));
        SealSource seal =
                new SealSource(
                        SET_ID,
                        REV_ID,
                        "TOEIC",
                        null,
                        null,
                        List.of(readingGroup),
                        List.of(groupedQuestion(1, GROUP_ID)));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-26T10:00:00Z"),
                        "PRACTICE",
                        "c".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        assertThat(built.groupRows().getFirst().privateJson()).isNull();
    }

    @Test
    void shuffledIsDeterministicAndKeyFollows() throws Exception {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000011");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000012");
        UUID opt3 = UUID.fromString("00000000-0000-4000-8000-000000000013");
        UUID opt4 = UUID.fromString("00000000-0000-4000-8000-000000000014");
        UUID requestId = UUID.fromString("11111111-1111-4111-8111-111111111111");

        SealQuestion grammarQ =
                new SealQuestion(
                        Q_ID,
                        REV_ID,
                        1,
                        null,
                        null,
                        "GRAMMAR",
                        null,
                        "GRAMMAR_MCQ",
                        "PRACTICE",
                        "MCQ",
                        "SHUFFLED",
                        "PROMPT_AND_OPTIONS",
                        null,
                        "She ___ to work yesterday.",
                        null,
                        List.of(),
                        List.of(),
                        List.of(
                                new SealOption(opt1, 1, null, "go", null),
                                new SealOption(opt2, 2, null, "went", null),
                                new SealOption(opt3, 3, null, "going", null),
                                new SealOption(opt4, 4, null, "goes", null)),
                        opt2,
                        "Past simple.",
                        List.of(),
                        null,
                        TOPIC_ID,
                        Set.of(TOPIC_ID),
                        Set.of());
        SealSource seal =
                new SealSource(null, null, "GRAMMAR", null, null, List.of(), List.of(grammarQ));

        BuiltSnapshot first =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        requestId,
                        USER_ID,
                        Instant.now(),
                        "PRACTICE",
                        "d".repeat(64),
                        "GRAMMAR_TOPIC",
                        TOPIC_ID,
                        null,
                        seal,
                        MAPPER);
        BuiltSnapshot second =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        requestId,
                        USER_ID,
                        Instant.now(),
                        "PRACTICE",
                        "d".repeat(64),
                        "GRAMMAR_TOPIC",
                        TOPIC_ID,
                        null,
                        seal,
                        MAPPER);

        assertThat(first.optionRows())
                .extracting(OptionRow::sourceOptionId)
                .containsExactlyElementsOf(
                        second.optionRows().stream().map(OptionRow::sourceOptionId).toList());

        JsonNode answerKey = MAPPER.readTree(first.questionRows().getFirst().keyJson());
        UUID keyOptionId = UUID.fromString(answerKey.path("correct_option_snapshot_id").asText());
        int keyOrdinal = answerKey.path("correct_option_ordinal").asInt();

        OptionRow matched =
                first.optionRows().stream()
                        .filter(o -> o.id().equals(keyOptionId))
                        .findFirst()
                        .orElseThrow();
        assertThat(matched.sourceOptionId()).isEqualTo(opt2);
        assertThat(matched.position()).isEqualTo(keyOrdinal);
    }

    @Test
    void outputValidatesAgainstSchemaV1() throws Exception {
        SealGroup group =
                new SealGroup(
                        GROUP_ID,
                        REV_ID,
                        1,
                        3,
                        "AUDIO_CONVERSATION",
                        "Group title",
                        1,
                        2,
                        Map.of(),
                        List.of(
                                new SealMaterial(
                                        "audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        1,
                                        MEDIA_ID,
                                        "{\"duration_ms\":10000}"),
                                new SealMaterial(
                                        "transcript",
                                        "TRANSCRIPT",
                                        "AFTER_SUBMIT",
                                        2,
                                        null,
                                        "{\"turns\":[{\"speaker\":\"A\",\"text\":\"hello\"}]}")));
        SealSource seal =
                new SealSource(
                        SET_ID,
                        REV_ID,
                        "TOEIC",
                        null,
                        null,
                        List.of(group),
                        List.of(groupedQuestion(1, GROUP_ID)));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-26T10:00:00Z"),
                        "PRACTICE",
                        "e".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        JsonNode sourceConfig = MAPPER.readTree(built.attemptRow().sourceConfigJson());
        assertThat(sourceConfig.path("category").asText()).isEqualTo("TOEIC");
        assertThat(sourceConfig.path("mode").asText()).isEqualTo("PRACTICE");
        assertThat(sourceConfig.path("questionCount").asInt()).isEqualTo(1);
        assertThat(sourceConfig.path("practiceSetId").asText()).isEqualTo(SET_ID.toString());

        JsonNode pub = MAPPER.readTree(built.groupRows().getFirst().publicJson());
        assertThat(pub.path("schema_version").asInt()).isEqualTo(1);
        assertThat(pub.path("category").asText()).isEqualTo("TOEIC");
        assertThat(pub.path("part_number").asInt()).isEqualTo(3);
        assertThat(pub.path("group_type").asText()).isEqualTo("AUDIO_CONVERSATION");
        assertThat(pub.path("speaker_count").asInt()).isEqualTo(2);
        assertThat(pub.path("materials").isArray()).isTrue();
        assertThat(pub.path("materials").get(0).path("visibility").asText())
                .isEqualTo("BEFORE_SUBMIT");

        JsonNode priv = MAPPER.readTree(built.groupRows().getFirst().privateJson());
        assertThat(priv.path("schema_version").asInt()).isEqualTo(1);
        assertThat(priv.path("materials").get(0).path("visibility").asText())
                .isEqualTo("AFTER_SUBMIT");

        QuestionSnapshotRow qRow = built.questionRows().getFirst();
        JsonNode qJson = MAPPER.readTree(qRow.questionJson());
        assertThat(qJson.path("schema_version").asInt()).isEqualTo(1);
        assertThat(qJson.path("category").asText()).isEqualTo("TOEIC");
        assertThat(qJson.path("part_number").asInt()).isEqualTo(3);
        assertThat(qJson.path("question_type_code").asText()).isEqualTo("LISTENING_MCQ");
        assertThat(qJson.path("practice_mode").asText()).isEqualTo("PRACTICE");
        assertThat(qJson.path("option_order").asText()).isEqualTo("FIXED");
        assertThat(qJson.path("option_display").asText()).isEqualTo("PROMPT_AND_OPTIONS");
        assertThat(qJson.path("question_kind").asText()).isEqualTo("MCQ");
        assertThat(qJson.path("refs").get(0).path("material_key").asText()).isEqualTo("audio");
        assertThat(qJson.path("meta").has("topic_ids")).isTrue();
        assertThat(qJson.path("meta").has("word_sense_ids")).isTrue();

        JsonNode keyJson = MAPPER.readTree(qRow.keyJson());
        assertThat(keyJson.path("schema_version").asInt()).isEqualTo(1);
        assertThat(keyJson.hasNonNull("correct_option_snapshot_id")).isTrue();
        assertThat(keyJson.path("correct_option_ordinal").asInt()).isEqualTo(1);
        assertThat(keyJson.path("explanation").asText()).isEqualTo("Explained.");
        assertThat(keyJson.path("evidence").get(0).path("anchor").asText()).isEqualTo("turn:1");
    }

    private static SealQuestion groupedQuestion(int displayNumber, UUID groupId) {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000101");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000102");
        return new SealQuestion(
                Q_ID,
                REV_ID,
                displayNumber,
                groupId,
                1,
                "TOEIC",
                3,
                "LISTENING_MCQ",
                "PRACTICE",
                "MCQ",
                "FIXED",
                "PROMPT_AND_OPTIONS",
                null,
                "Where does this conversation take place?",
                null,
                List.of(new SealRef("audio", "turn:1")),
                List.of(),
                List.of(
                        new SealOption(opt1, 1, "A", "At an office.", null),
                        new SealOption(opt2, 2, "B", "At a park.", null)),
                opt1,
                "Explained.",
                List.of(new SealRef("transcript", "turn:1")),
                null,
                null,
                Set.of(),
                Set.of());
    }
}
