package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class SnapshotBuilderTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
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
        assertThat(
                        built.activeResponse()
                                .questions()
                                .getFirst()
                                .materials()
                                .getFirst()
                                .body()
                                .path("duration_ms")
                                .asInt())
                .isEqualTo(5000);

        JsonNode answerKey = MAPPER.readTree(built.questionRows().getFirst().keyJson());
        JsonNode transcripts = answerKey.path("option_transcripts");
        assertThat(transcripts.size()).isEqualTo(3);
        assertThat(transcripts.get(0).path("label").asString()).isEqualTo("A");
        assertThat(transcripts.get(0).path("speaker").asString()).isEqualTo("B");
        assertThat(transcripts.get(0).path("text").asString()).isEqualTo("In the conference room.");
        assertThat(transcripts.get(1).path("text").asString()).isEqualTo("At three o'clock.");
        assertThat(answerKey.path("prompt_transcript").path("text").asString())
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
        UUID keyOptionId = UUID.fromString(answerKey.path("correct_option_snapshot_id").asString());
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
                        "CONVERSATION",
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
                                        "{\"duration_seconds\":41}"),
                                new SealMaterial(
                                        "transcript",
                                        "TRANSCRIPT",
                                        "AFTER_SUBMIT",
                                        2,
                                        null,
                                        "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"hello\"}]}")));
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
        assertThat(sourceConfig.path("category").asString()).isEqualTo("TOEIC");
        assertThat(sourceConfig.path("mode").asString()).isEqualTo("PRACTICE");
        assertThat(sourceConfig.path("questionCount").asInt()).isEqualTo(1);
        assertThat(sourceConfig.path("practiceSetId").asString()).isEqualTo(SET_ID.toString());

        JsonNode pub = MAPPER.readTree(built.groupRows().getFirst().publicJson());
        assertThat(pub.path("schema_version").isInt()).isTrue();
        assertThat(pub.path("schema_version").asInt()).isEqualTo(1);
        assertThat(pub.path("category").asString()).isEqualTo("TOEIC");
        assertThat(pub.path("part_number").isInt()).isTrue();
        assertThat(pub.path("part_number").asInt()).isEqualTo(3);
        assertThat(pub.path("group_type").asString())
                .isIn("CONVERSATION", "TALK", "TEXT_COMPLETION", "PASSAGE");
        assertThat(pub.path("group_type").asString()).isEqualTo("CONVERSATION");
        assertThat(pub.path("title").asString()).isEqualTo("Group title");
        assertThat(pub.path("speaker_count").isInt()).isTrue();
        assertThat(pub.path("speaker_count").asInt()).isEqualTo(2);
        assertThat(pub.path("materials").isArray()).isTrue();
        JsonNode audioMat = pub.path("materials").get(0);
        assertThat(audioMat.path("material_key").asString()).isEqualTo("audio");
        assertThat(audioMat.path("material_type").asString()).isEqualTo("AUDIO");
        assertThat(audioMat.path("visibility").asString()).isEqualTo("BEFORE_SUBMIT");
        assertThat(audioMat.path("position").isInt()).isTrue();
        assertThat(audioMat.path("media_asset_id").asString()).isEqualTo(MEDIA_ID.toString());
        assertThat(audioMat.path("body").path("duration_seconds").asInt()).isEqualTo(41);

        JsonNode priv = MAPPER.readTree(built.groupRows().getFirst().privateJson());
        assertThat(priv.path("schema_version").asInt()).isEqualTo(1);
        assertThat(priv.path("materials").isArray()).isTrue();
        JsonNode trMat = priv.path("materials").get(0);
        assertThat(trMat.path("material_key").asString()).isEqualTo("transcript");
        assertThat(trMat.path("material_type").asString()).isEqualTo("TRANSCRIPT");
        assertThat(trMat.path("visibility").asString()).isEqualTo("AFTER_SUBMIT");
        JsonNode seg0 = trMat.path("body").path("segments").get(0);
        assertThat(seg0.path("type").asString()).isEqualTo("speech");
        assertThat(seg0.path("speaker").asString()).isEqualTo("W-Am");
        assertThat(seg0.path("text").asString()).isEqualTo("hello");

        QuestionSnapshotRow qRow = built.questionRows().getFirst();
        JsonNode qJson = MAPPER.readTree(qRow.questionJson());
        assertThat(qJson.path("schema_version").asInt()).isEqualTo(1);
        assertThat(qJson.path("category").asString()).isEqualTo("TOEIC");
        assertThat(qJson.path("part_number").isInt()).isTrue();
        assertThat(qJson.path("part_number").asInt()).isEqualTo(3);
        assertThat(qJson.path("question_type_code").asString()).isEqualTo("SINGLE_CHOICE");
        assertThat(qJson.path("practice_mode").asString()).isEqualTo("STANDARD");
        assertThat(qJson.path("option_order").asString()).isEqualTo("FIXED");
        assertThat(qJson.path("option_display").asString()).isEqualTo("TEXT");
        assertThat(qJson.path("question_kind").asString()).isEqualTo("STANDARD");
        assertThat(qJson.path("prompt").isTextual()).isTrue();
        assertThat(qJson.path("refs").get(0).path("material_key").asString()).isEqualTo("audio");
        assertThat(qJson.path("materials").isArray()).isTrue();
        assertThat(qJson.path("meta").has("topic_ids")).isTrue();
        assertThat(qJson.path("meta").path("topic_ids").isArray()).isTrue();
        assertThat(qJson.path("meta").has("word_sense_ids")).isTrue();
        assertThat(qJson.path("meta").path("word_sense_ids").isArray()).isTrue();

        JsonNode keyJson = MAPPER.readTree(qRow.keyJson());
        assertThat(keyJson.path("schema_version").asInt()).isEqualTo(1);
        assertThat(keyJson.hasNonNull("correct_option_snapshot_id")).isTrue();
        assertThat(keyJson.path("correct_option_ordinal").isInt()).isTrue();
        assertThat(keyJson.path("correct_option_ordinal").asInt()).isEqualTo(1);
        assertThat(keyJson.path("explanation").asString()).isEqualTo("Explained.");
        assertThat(keyJson.path("evidence").get(0).path("material_key").asString())
                .isEqualTo("transcript");
        assertThat(keyJson.path("evidence").get(0).has("anchor")).isFalse();
    }

    @Test
    void templateCacheReusesJsonAcrossAttemptsAndMissesOnContentChange() throws Exception {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000201");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000202");
        SealGroup group =
                new SealGroup(
                        GROUP_ID,
                        REV_ID,
                        1,
                        7,
                        "PASSAGE",
                        "Reading V1",
                        1,
                        null,
                        Map.of(),
                        List.of(
                                new SealMaterial(
                                        "passage",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"blocks\":[{\"type\":\"paragraph\",\"inlines\":[{\"type\":\"text\",\"text\":\"Passage v1\"}]}]}"),
                                new SealMaterial(
                                        "audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        2,
                                        MEDIA_ID,
                                        "{\"duration_seconds\":10}")));
        SealQuestion qV1 =
                new SealQuestion(
                        Q_ID,
                        REV_ID,
                        1,
                        GROUP_ID,
                        1,
                        "TOEIC",
                        7,
                        "SINGLE_CHOICE",
                        "STANDARD",
                        "STANDARD",
                        "FIXED",
                        "TEXT",
                        null,
                        "Question v1",
                        null,
                        List.of(new SealRef("passage", null)),
                        List.of(),
                        List.of(
                                new SealOption(opt1, 1, "A", "Yes", null),
                                new SealOption(opt2, 2, "B", "No", null)),
                        opt1,
                        "Because v1",
                        List.of(new SealRef("passage", null)),
                        null,
                        null,
                        Set.of(),
                        Set.of());
        SealSource sealV1 =
                new SealSource(SET_ID, REV_ID, "TOEIC", null, null, List.of(group), List.of(qV1));

        UUID attempt1 = UUID.randomUUID();
        UUID attempt2 = UUID.randomUUID();
        BuiltSnapshot snap1 =
                SnapshotBuilder.build(
                        attempt1,
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-28T10:00:00Z"),
                        "PRACTICE",
                        "1".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        sealV1,
                        MAPPER);
        BuiltSnapshot snap2 =
                SnapshotBuilder.build(
                        attempt2,
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-28T10:01:00Z"),
                        "PRACTICE",
                        "2".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        sealV1,
                        MAPPER);

        // Same immutable DB content -> exact same serialized template JSON, but fresh
        // snapshot/option IDs & media URLs.
        assertThat(snap2.groupRows().getFirst().publicJson())
                .isEqualTo(snap1.groupRows().getFirst().publicJson());
        assertThat(snap2.questionRows().getFirst().questionJson())
                .isEqualTo(snap1.questionRows().getFirst().questionJson());
        assertThat(snap2.questionRows().getFirst().id())
                .isNotEqualTo(snap1.questionRows().getFirst().id());
        assertThat(snap2.optionRows().getFirst().id())
                .isNotEqualTo(snap1.optionRows().getFirst().id());
        assertThat(snap2.activeResponse().groups().getFirst().materials().get(1).mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + MEDIA_ID);

        // Mutated content with identical group/question IDs and revisionIds must miss cache.
        SealGroup groupMutated =
                new SealGroup(
                        GROUP_ID,
                        REV_ID,
                        1,
                        7,
                        "PASSAGE",
                        "Reading V1",
                        1,
                        null,
                        Map.of(),
                        List.of(
                                new SealMaterial(
                                        "passage",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"blocks\":[{\"type\":\"paragraph\",\"inlines\":[{\"type\":\"text\",\"text\":\"Passage MUTATED\"}]}]}"),
                                new SealMaterial(
                                        "audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        2,
                                        MEDIA_ID,
                                        "{\"duration_seconds\":10}")));
        SealQuestion qMutated =
                new SealQuestion(
                        Q_ID,
                        REV_ID,
                        1,
                        GROUP_ID,
                        1,
                        "TOEIC",
                        7,
                        "SINGLE_CHOICE",
                        "STANDARD",
                        "STANDARD",
                        "FIXED",
                        "TEXT",
                        null,
                        "MUTATED prompt",
                        null,
                        List.of(new SealRef("passage", null)),
                        List.of(),
                        qV1.options(),
                        opt1,
                        "Because v1",
                        List.of(new SealRef("passage", null)),
                        null,
                        null,
                        Set.of(),
                        Set.of());
        BuiltSnapshot snapMutated =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-28T10:02:00Z"),
                        "PRACTICE",
                        "3".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        new SealSource(
                                SET_ID,
                                REV_ID,
                                "TOEIC",
                                null,
                                null,
                                List.of(groupMutated),
                                List.of(qMutated)),
                        MAPPER);

        assertThat(snapMutated.groupRows().getFirst().publicJson()).contains("Passage MUTATED");
        assertThat(snapMutated.questionRows().getFirst().questionJson()).contains("MUTATED prompt");
        assertThat(snapMutated.activeResponse().questions().getFirst().prompt())
                .isEqualTo("MUTATED prompt");
    }

    @Test
    void fastAnswerKeyJsonMatchesExpectedTreeForTextAndLabelOnlyWithSpecialChars() {
        UUID opt1 = UUID.fromString("00000000-0000-4000-8000-000000000301");
        UUID opt2 = UUID.fromString("00000000-0000-4000-8000-000000000302");
        UUID opt3 = UUID.fromString("00000000-0000-4000-8000-000000000303");

        String specialExplanation = "Quote \"here\"\nNewline\tTab & unicode: Tiếng Việt — 日本語";
        SealQuestion labelOnlyQ =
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
                                new SealOption(opt1, 1, "A", "Line 1\n\"Quoted\" café", "M-Am"),
                                new SealOption(opt2, 2, "B", "Đáp án đúng \\ slash", "W-Br"),
                                new SealOption(opt3, 3, "C", "Option C\t日本語", null)),
                        opt2,
                        specialExplanation,
                        List.of(new SealRef("q_audio", "msg-1")),
                        new SealSpoken("W-Am", "Where's \"the\" file?\nCheck drawer #2."),
                        null,
                        Set.of(),
                        Set.of());

        UUID q2Id = UUID.fromString("e5000000-0010-4000-8000-000000000099");
        UUID opt4 = UUID.fromString("00000000-0000-4000-8000-000000000304");
        UUID opt5 = UUID.fromString("00000000-0000-4000-8000-000000000305");
        SealQuestion textQ =
                new SealQuestion(
                        q2Id,
                        REV_ID,
                        2,
                        null,
                        null,
                        "TOEIC",
                        5,
                        "SINGLE_CHOICE",
                        "STANDARD",
                        "STANDARD",
                        "FIXED",
                        "TEXT",
                        null,
                        "Prompt \"text\"",
                        null,
                        List.of(),
                        List.of(),
                        List.of(
                                new SealOption(opt4, 1, "A", "Choice A", null),
                                new SealOption(opt5, 2, "B", "Choice B", null)),
                        opt4,
                        "Giải thích:\n\"Vì đây là đáp án đúng.\"",
                        List.of(),
                        null,
                        null,
                        Set.of(),
                        Set.of());

        SealSource seal =
                new SealSource(
                        SET_ID, REV_ID, "TOEIC", null, null, List.of(), List.of(labelOnlyQ, textQ));

        BuiltSnapshot built =
                SnapshotBuilder.build(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        USER_ID,
                        Instant.parse("2026-11-28T11:00:00Z"),
                        "PRACTICE",
                        "f".repeat(64),
                        "PRACTICE_SET",
                        null,
                        null,
                        seal,
                        MAPPER);

        QuestionSnapshotRow labelRow = built.questionRows().get(0);
        UUID labelCorrectSnapId =
                built.optionRows().stream()
                        .filter(o -> o.snapshotId().equals(labelRow.id()) && o.position() == 2)
                        .findFirst()
                        .orElseThrow()
                        .id();
        var expectedLabelTree = MAPPER.createObjectNode();
        expectedLabelTree.put("schema_version", 1);
        expectedLabelTree.put("correct_option_snapshot_id", labelCorrectSnapId.toString());
        expectedLabelTree.put("correct_option_ordinal", 2);
        expectedLabelTree.put("explanation", specialExplanation);
        var evArr = expectedLabelTree.putArray("evidence");
        var evItem = evArr.addObject();
        evItem.put("material_key", "q_audio");
        evItem.put("anchor", "msg-1");
        var trArr = expectedLabelTree.putArray("option_transcripts");
        var tr1 = trArr.addObject();
        tr1.put("ordinal", 1);
        tr1.put("label", "A");
        tr1.put("speaker", "M-Am");
        tr1.put("text", "Line 1\n\"Quoted\" café");
        var tr2 = trArr.addObject();
        tr2.put("ordinal", 2);
        tr2.put("label", "B");
        tr2.put("speaker", "W-Br");
        tr2.put("text", "Đáp án đúng \\ slash");
        var tr3 = trArr.addObject();
        tr3.put("ordinal", 3);
        tr3.put("label", "C");
        tr3.putNull("speaker");
        tr3.put("text", "Option C\t日本語");
        var ptNode = expectedLabelTree.putObject("prompt_transcript");
        ptNode.put("speaker", "W-Am");
        ptNode.put("text", "Where's \"the\" file?\nCheck drawer #2.");

        assertThat(MAPPER.readTree(labelRow.keyJson())).isEqualTo(expectedLabelTree);

        QuestionSnapshotRow textRow = built.questionRows().get(1);
        UUID textCorrectSnapId =
                built.optionRows().stream()
                        .filter(o -> o.snapshotId().equals(textRow.id()) && o.position() == 1)
                        .findFirst()
                        .orElseThrow()
                        .id();
        var expectedTextTree = MAPPER.createObjectNode();
        expectedTextTree.put("schema_version", 1);
        expectedTextTree.put("correct_option_snapshot_id", textCorrectSnapId.toString());
        expectedTextTree.put("correct_option_ordinal", 1);
        expectedTextTree.put("explanation", "Giải thích:\n\"Vì đây là đáp án đúng.\"");
        expectedTextTree.putArray("evidence");

        assertThat(MAPPER.readTree(textRow.keyJson())).isEqualTo(expectedTextTree);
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
                "SINGLE_CHOICE",
                "STANDARD",
                "STANDARD",
                "FIXED",
                "TEXT",
                null,
                "Where does this conversation take place?",
                null,
                List.of(new SealRef("audio", null)),
                List.of(),
                List.of(
                        new SealOption(opt1, 1, "A", "At an office.", null),
                        new SealOption(opt2, 2, "B", "At a park.", null)),
                opt1,
                "Explained.",
                List.of(new SealRef("transcript", null)),
                null,
                null,
                Set.of(),
                Set.of());
    }
}
