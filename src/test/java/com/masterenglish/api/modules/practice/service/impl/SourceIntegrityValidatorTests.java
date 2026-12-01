package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SourceIntegrityValidatorTests {

    private final SourceIntegrityValidator validator =
            new SourceIntegrityValidator(new ObjectMapper());

    private static final UUID IMG_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001");
    private static final UUID AUD_ID = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002");

    private static Map<UUID, MediaDescriptor> validMedia() {
        return Map.of(
                IMG_ID,
                new MediaDescriptor(IMG_ID, "IMAGE", "image/jpeg", 50_000, null, "READY"),
                AUD_ID,
                new MediaDescriptor(AUD_ID, "AUDIO", "audio/mpeg", 160_000, 15_000, "READY"));
    }

    @Test
    void v01TableRowWidthMatchesHeaders() {
        RawUnit valid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "tbl",
                                        "TABLE",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"headers\":[\"A\",\"B\"],\"rows\":[[\"1\",\"2\"]]}")),
                        2,
                        List.of(),
                        "STANDARD");
        assertThat(validator.validateUnit(valid, validMedia())).isEmpty();

        RawUnit invalid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "tbl",
                                        "TABLE",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"headers\":[\"A\",\"B\"],\"rows\":[[\"1\"]]}")),
                        2,
                        List.of(),
                        "STANDARD");
        assertThat(validator.validateUnit(invalid, validMedia())).contains("V-01");
    }

    @Test
    void v02ChatAnchorsAreUnique() {
        RawUnit valid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "chat",
                                        "CHAT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"channel\":\"ONLINE_CHAT\",\"messages\":[{\"anchor\":\"a1\",\"author\":\"A\",\"time\":\"9:00 A.M.\",\"text\":\"Hi\"},{\"anchor\":\"a2\",\"author\":\"B\",\"time\":\"9:01 A.M.\",\"text\":\"Yo\"}]}")),
                        2,
                        List.of(),
                        "STANDARD");
        assertThat(validator.validateUnit(valid, validMedia())).isEmpty();

        RawUnit invalid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "chat",
                                        "CHAT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        "{\"channel\":\"ONLINE_CHAT\",\"messages\":[{\"anchor\":\"a1\",\"author\":\"A\",\"time\":\"9:00 A.M.\",\"text\":\"Hi\"},{\"anchor\":\"a1\",\"author\":\"B\",\"time\":\"9:01 A.M.\",\"text\":\"Yo\"}]}")),
                        2,
                        List.of(),
                        "STANDARD");
        assertThat(validator.validateUnit(invalid, validMedia())).contains("V-02");
    }

    @Test
    void v03Part6BlanksMatchQuestions() {
        String validBody =
                "{\"document_kind\":\"EMAIL\",\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                        + "{\"type\":\"blank\",\"blank_key\":\"b1\"},"
                        + "{\"type\":\"blank\",\"blank_key\":\"b2\"},"
                        + "{\"type\":\"blank\",\"blank_key\":\"b3\"},"
                        + "{\"type\":\"blank\",\"blank_key\":\"b4\"}]}]}";
        assertThat(validator.validateUnit(p6Unit(validBody), validMedia())).isEmpty();

        String missingB4 =
                "{\"document_kind\":\"EMAIL\",\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                        + "{\"type\":\"blank\",\"blank_key\":\"b1\"},"
                        + "{\"type\":\"blank\",\"blank_key\":\"b2\"},"
                        + "{\"type\":\"blank\",\"blank_key\":\"b3\"}]}]}";
        assertThat(validator.validateUnit(p6Unit(missingB4), validMedia())).contains("V-03");
    }

    @Test
    void v04InsertPositionsCompleteOneToFour() {
        String validInsert =
                "{\"document_kind\":\"MEMO\",\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                        + "{\"type\":\"insert\",\"position\":1},"
                        + "{\"type\":\"insert\",\"position\":2},"
                        + "{\"type\":\"insert\",\"position\":3},"
                        + "{\"type\":\"insert\",\"position\":4}]}]}";
        RawUnit valid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "memo",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        validInsert)),
                        2,
                        List.of(new SealRef("memo", null)),
                        "INSERTION_POSITION");
        assertThat(validator.validateUnit(valid, validMedia())).isEmpty();

        String incompleteInsert =
                "{\"document_kind\":\"MEMO\",\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                        + "{\"type\":\"insert\",\"position\":1},"
                        + "{\"type\":\"insert\",\"position\":2},"
                        + "{\"type\":\"insert\",\"position\":3}]}]}";
        RawUnit invalid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "memo",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        incompleteInsert)),
                        2,
                        List.of(new SealRef("memo", null)),
                        "INSERTION_POSITION");
        assertThat(validator.validateUnit(invalid, validMedia())).contains("V-04");

        String nonIntInsert =
                "{\"document_kind\":\"MEMO\",\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                        + "{\"type\":\"insert\",\"position\":\"1\"}]}]}";
        RawUnit malformedInsert =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "memo",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        nonIntInsert)),
                        2,
                        List.of(new SealRef("memo", null)),
                        "INSERTION_POSITION");
        assertThat(validator.validateUnit(malformedInsert, validMedia())).contains("V-04");
    }

    @Test
    void v05RefsAndEvidenceResolve() {
        String chatBody =
                "{\"channel\":\"ONLINE_CHAT\",\"messages\":[{\"anchor\":\"t1\",\"author\":\"A\",\"time\":\"9:00 A.M.\",\"text\":\"Hi\"},{\"anchor\":\"t2\",\"author\":\"B\",\"time\":\"9:01 A.M.\",\"text\":\"Yo\"}]}";
        RawUnit valid =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "chat", "CHAT", "BEFORE_SUBMIT", 1, null, chatBody)),
                        2,
                        List.of(new SealRef("chat", "t1")),
                        "INTENT");
        assertThat(validator.validateUnit(valid, validMedia())).isEmpty();

        RawUnit brokenAnchor =
                p7Unit(
                        List.of(
                                new RawMaterial(
                                        "chat", "CHAT", "BEFORE_SUBMIT", 1, null, chatBody)),
                        2,
                        List.of(new SealRef("chat", "missing")),
                        "INTENT");
        assertThat(validator.validateUnit(brokenAnchor, validMedia())).contains("V-05");
    }

    @Test
    void v09Part3SpeakerCountMustBeTwoOrThree() {
        String twoSpeakers =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Hi\"},{\"type\":\"speech\",\"speaker\":\"M-Cn\",\"text\":\"Hello\"}]}";
        assertThat(validator.validateUnit(p3Unit(twoSpeakers, 3, "AFTER_SUBMIT"), validMedia()))
                .isEmpty();

        String oneSpeaker =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Monologue\"}]}";
        assertThat(validator.validateUnit(p3Unit(oneSpeaker, 3, "AFTER_SUBMIT"), validMedia()))
                .contains("V-09");
    }

    @Test
    void v10TranscriptEndMsGreaterThanStartMs() {
        String valid =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Hi\",\"start_ms\":0,\"end_ms\":1500},{\"type\":\"speech\",\"speaker\":\"M-Cn\",\"text\":\"Yo\",\"start_ms\":1500,\"end_ms\":3000}]}";
        assertThat(validator.validateUnit(p3Unit(valid, 3, "AFTER_SUBMIT"), validMedia()))
                .isEmpty();

        String invalid =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Hi\",\"start_ms\":2000,\"end_ms\":1500},{\"type\":\"speech\",\"speaker\":\"M-Cn\",\"text\":\"Yo\"}]}";
        assertThat(validator.validateUnit(p3Unit(invalid, 3, "AFTER_SUBMIT"), validMedia()))
                .contains("V-10");
    }

    @Test
    void v14PartAndMediaRules() {
        // Valid P1: 4 options, FIXED, speakers, 1 IMAGE + 1 AUDIO READY <= 20 MiB
        assertThat(validator.validateUnit(p1Unit(4), validMedia())).isEmpty();
        // Invalid P1: 3 options
        assertThat(validator.validateUnit(p1Unit(3), validMedia())).contains("V-14");
        // Invalid AUDIO: FAILED status
        Map<UUID, MediaDescriptor> failedAudio =
                Map.of(
                        IMG_ID,
                        new MediaDescriptor(IMG_ID, "IMAGE", "image/jpeg", 50_000, null, "READY"),
                        AUD_ID,
                        new MediaDescriptor(
                                AUD_ID, "AUDIO", "audio/mpeg", 160_000, 15_000, "FAILED"));
        assertThat(validator.validateUnit(p1Unit(4), failedAudio)).contains("V-14");

        // Invalid grouped question with mismatched partNumber (P7 group containing P6 question)
        UUID gId = UUID.randomUUID();
        RawGroup p7Group =
                new RawGroup(
                        gId, UUID.randomUUID(), "TOEIC", 7, "PASSAGE", "Pass", true, List.of());
        RawUnit mismatchedPart =
                new RawUnit(
                        gId,
                        p7Group,
                        List.of(
                                simpleGroupedQ(gId, 7, 1, null, "STANDARD", List.of()),
                                simpleGroupedQ(gId, 6, 2, null, "STANDARD", List.of())));
        assertThat(validator.validateUnit(mismatchedPart, validMedia())).contains("V-14");
    }

    @Test
    void v15TranscriptMustBeAfterSubmit() {
        String twoSpeakers =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Hi\"},{\"type\":\"speech\",\"speaker\":\"M-Cn\",\"text\":\"Hello\"}]}";
        assertThat(validator.validateUnit(p3Unit(twoSpeakers, 3, "AFTER_SUBMIT"), validMedia()))
                .isEmpty();
        assertThat(validator.validateUnit(p3Unit(twoSpeakers, 3, "BEFORE_SUBMIT"), validMedia()))
                .contains("V-15");
    }

    @Test
    void v16ExactlyOneCorrectOption() {
        assertThat(validator.validateUnit(p1Unit(4), validMedia())).isEmpty();

        UUID qId = UUID.randomUUID();
        List<RawOption> twoCorrect =
                List.of(
                        new RawOption(UUID.randomUUID(), 1, "A", "M-Au", true),
                        new RawOption(UUID.randomUUID(), 2, "B", "M-Au", true),
                        new RawOption(UUID.randomUUID(), 3, "C", "M-Au", false),
                        new RawOption(UUID.randomUUID(), 4, "D", "M-Au", false));
        RawUnit invalid =
                new RawUnit(
                        qId,
                        null,
                        List.of(
                                new RawQuestion(
                                        qId,
                                        UUID.randomUUID(),
                                        "TOEIC",
                                        1,
                                        null,
                                        null,
                                        "SINGLE_CHOICE",
                                        "STANDARD",
                                        "MEDIUM",
                                        "STANDARD",
                                        "FIXED",
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        "Exp",
                                        List.of(),
                                        List.of(),
                                        true,
                                        Set.of(),
                                        Set.of(),
                                        null,
                                        twoCorrect,
                                        List.of(
                                                new RawMaterial(
                                                        "photo",
                                                        "IMAGE",
                                                        "BEFORE_SUBMIT",
                                                        1,
                                                        IMG_ID,
                                                        "{\"alt_text\":\"x\"}"),
                                                new RawMaterial(
                                                        "audio",
                                                        "AUDIO",
                                                        "BEFORE_SUBMIT",
                                                        2,
                                                        AUD_ID,
                                                        "{\"duration_seconds\":15}")))));
        assertThat(validator.validateUnit(invalid, validMedia())).contains("V-16");
    }

    @Test
    void v17TotalQuestionCountMax200() {
        assertThatCode(() -> validator.validateTotalCount(200)).doesNotThrowAnyException();
        assertThatThrownBy(() -> validator.validateTotalCount(201))
                .isInstanceOf(IllegalStateException.class);
    }

    private static RawUnit p1Unit(int optionCount) {
        UUID qId = UUID.randomUUID();
        List<RawOption> opts = new ArrayList<>();
        for (int i = 1; i <= optionCount; i++) {
            opts.add(new RawOption(UUID.randomUUID(), i, "Stmt " + i, "M-Au", i == 1));
        }
        return new RawUnit(
                qId,
                null,
                List.of(
                        new RawQuestion(
                                qId,
                                UUID.randomUUID(),
                                "TOEIC",
                                1,
                                null,
                                null,
                                "SINGLE_CHOICE",
                                "STANDARD",
                                "MEDIUM",
                                "STANDARD",
                                "FIXED",
                                null,
                                null,
                                null,
                                null,
                                null,
                                "Exp",
                                List.of(),
                                List.of(),
                                true,
                                Set.of(),
                                Set.of(),
                                null,
                                opts,
                                List.of(
                                        new RawMaterial(
                                                "photo",
                                                "IMAGE",
                                                "BEFORE_SUBMIT",
                                                1,
                                                IMG_ID,
                                                "{\"alt_text\":\"x\"}"),
                                        new RawMaterial(
                                                "audio",
                                                "AUDIO",
                                                "BEFORE_SUBMIT",
                                                2,
                                                AUD_ID,
                                                "{\"duration_seconds\":15}")))));
    }

    private static RawUnit p3Unit(String transcriptJson, int qCount, String transcriptVisibility) {
        UUID gId = UUID.randomUUID();
        RawGroup g =
                new RawGroup(
                        gId,
                        UUID.randomUUID(),
                        "TOEIC",
                        3,
                        "CONVERSATION",
                        "Conv",
                        true,
                        List.of(
                                new RawMaterial(
                                        "audio",
                                        "AUDIO",
                                        "BEFORE_SUBMIT",
                                        1,
                                        AUD_ID,
                                        "{\"duration_seconds\":30}"),
                                new RawMaterial(
                                        "transcript",
                                        "TRANSCRIPT",
                                        transcriptVisibility,
                                        2,
                                        null,
                                        transcriptJson)));
        List<RawQuestion> qs = new ArrayList<>();
        for (int i = 1; i <= qCount; i++) {
            qs.add(simpleGroupedQ(gId, 3, i, null, "STANDARD", List.of()));
        }
        return new RawUnit(gId, g, qs);
    }

    private static RawUnit p6Unit(String emailJson) {
        UUID gId = UUID.randomUUID();
        RawGroup g =
                new RawGroup(
                        gId,
                        UUID.randomUUID(),
                        "TOEIC",
                        6,
                        "TEXT_COMPLETION",
                        "Email",
                        true,
                        List.of(
                                new RawMaterial(
                                        "email",
                                        "RICH_TEXT",
                                        "BEFORE_SUBMIT",
                                        1,
                                        null,
                                        emailJson)));
        List<RawQuestion> qs = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            qs.add(simpleGroupedQ(gId, 6, i, "b" + i, "STANDARD", List.of()));
        }
        return new RawUnit(gId, g, qs);
    }

    private static RawUnit p7Unit(
            List<RawMaterial> materials, int qCount, List<SealRef> firstQRefs, String firstKind) {
        UUID gId = UUID.randomUUID();
        RawGroup g =
                new RawGroup(
                        gId, UUID.randomUUID(), "TOEIC", 7, "PASSAGE", "Pass", true, materials);
        List<RawQuestion> qs = new ArrayList<>();
        for (int i = 1; i <= qCount; i++) {
            qs.add(
                    simpleGroupedQ(
                            gId,
                            7,
                            i,
                            null,
                            i == 1 ? firstKind : "STANDARD",
                            i == 1 ? firstQRefs : List.of()));
        }
        return new RawUnit(gId, g, qs);
    }

    private static RawQuestion simpleGroupedQ(
            UUID gId, int part, int pos, String blankKey, String kind, List<SealRef> refs) {
        List<RawOption> opts = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            opts.add(new RawOption(UUID.randomUUID(), i, "Opt " + i, null, i == 1));
        }
        return new RawQuestion(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TOEIC",
                part,
                gId,
                pos,
                "SINGLE_CHOICE",
                "STANDARD",
                "MEDIUM",
                kind,
                "FIXED",
                blankKey,
                part == 6 ? null : "Prompt " + pos,
                "INSERTION_POSITION".equals(kind) ? "Insert sentence." : null,
                null,
                null,
                "Exp",
                refs,
                List.of(),
                true,
                Set.of(),
                Set.of(),
                null,
                opts,
                List.of());
    }

    @Test
    void v14QuestionLevelAfterSubmitMaterialRejected() {
        // Schema v1 has no private slot for question materials; sealing would silently drop it.
        RawUnit unit = p7Unit(List.of(), 2, List.of(), "STANDARD");
        RawQuestion first = unit.questions().get(0);
        RawMaterial privateMaterial =
                new RawMaterial("why", "RICH_TEXT", "AFTER_SUBMIT", 1, null, "{\"blocks\":[]}");

        assertThat(violationsWithFirst(unit, first.options(), List.of(privateMaterial)))
                .contains("V-14");
    }

    @Test
    void v14ToeicPart3To7NeedsFourOptions() {
        RawUnit unit = p7Unit(List.of(), 2, List.of(), "STANDARD");
        RawQuestion first = unit.questions().get(0);

        assertThat(violationsWithFirst(unit, first.options().subList(0, 2), first.materials()))
                .contains("V-14");
    }

    @Test
    void v13PromptRequiredExceptPart1Part2Part6AndListenAndChoose() {
        RawUnit p3MissingPrompt = replaceFirstQuestionPrompt(p3TwoSpeakerValidUnit(), null);
        assertThat(validator.validateUnit(p3MissingPrompt, validMedia())).contains("V-13");

        RawUnit p7MissingPrompt =
                replaceFirstQuestionPrompt(p7Unit(List.of(), 2, List.of(), "STANDARD"), "   ");
        assertThat(validator.validateUnit(p7MissingPrompt, validMedia())).contains("V-13");

        RawUnit p5MissingPrompt =
                new RawUnit(
                        UUID.randomUUID(),
                        null,
                        List.of(standaloneToeicQuestion(5, null, List.of())));
        assertThat(validator.validateUnit(p5MissingPrompt, validMedia())).contains("V-13");

        RawUnit p6MissingPromptAllowed =
                new RawUnit(
                        UUID.randomUUID(),
                        new RawGroup(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                "TOEIC",
                                6,
                                "TEXT_COMPLETION",
                                "P6",
                                true,
                                List.of(
                                        new RawMaterial(
                                                "doc",
                                                "RICH_TEXT",
                                                "BEFORE_SUBMIT",
                                                1,
                                                null,
                                                "{\"blocks\":[{\"type\":\"paragraph\",\"inlines\":["
                                                        + "{\"type\":\"blank\",\"blank_key\":\"b1\"},"
                                                        + "{\"type\":\"blank\",\"blank_key\":\"b2\"},"
                                                        + "{\"type\":\"blank\",\"blank_key\":\"b3\"},"
                                                        + "{\"type\":\"blank\",\"blank_key\":\"b4\"}"
                                                        + "]}]}"))),
                        List.of(
                                simpleGroupedQ(
                                        UUID.randomUUID(), 6, 1, "b1", "STANDARD", List.of()),
                                simpleGroupedQ(
                                        UUID.randomUUID(), 6, 2, "b2", "STANDARD", List.of()),
                                simpleGroupedQ(
                                        UUID.randomUUID(), 6, 3, "b3", "STANDARD", List.of()),
                                simpleGroupedQ(
                                        UUID.randomUUID(), 6, 4, "b4", "STANDARD", List.of())));
        assertThat(validator.validateUnit(p6MissingPromptAllowed, validMedia()))
                .doesNotContain("V-13");

        RawUnit grammarBlankPrompt =
                standaloneCategoryUnit("GRAMMAR", "STANDARD", " ", twoOptions(null));
        assertThat(validator.validateUnit(grammarBlankPrompt, validMedia())).contains("V-13");

        RawUnit vocabStandardNullPrompt =
                standaloneCategoryUnit("VOCABULARY", "STANDARD", null, twoOptions(null));
        assertThat(validator.validateUnit(vocabStandardNullPrompt, validMedia())).contains("V-13");

        RawUnit vocabListenNullPrompt =
                standaloneCategoryUnit("VOCABULARY", "LISTEN_AND_CHOOSE", null, twoOptions(null));
        assertThat(validator.validateUnit(vocabListenNullPrompt, validMedia()))
                .containsExactly("V-14");
    }

    @Test
    void v14GrammarAndStandardVocabularyNeedAtLeastTwoOptions() {
        List<RawOption> singleOption =
                List.of(new RawOption(UUID.randomUUID(), 1, "Only", null, true));
        assertThat(
                        validator.validateUnit(
                                standaloneCategoryUnit(
                                        "GRAMMAR", "STANDARD", "Prompt?", singleOption),
                                validMedia()))
                .contains("V-14");
        assertThat(
                        validator.validateUnit(
                                standaloneCategoryUnit(
                                        "VOCABULARY", "STANDARD", "Word", singleOption),
                                validMedia()))
                .contains("V-14");
    }

    @Test
    void vocabularyTranslationRequiresFourOptionsInBothDirections() {
        List<RawOption> four = new ArrayList<>(twoOptions(null));
        four.add(new RawOption(UUID.randomUUID(), 3, "Third", null, false));
        four.add(new RawOption(UUID.randomUUID(), 4, "Fourth", null, false));
        for (String mode : List.of("TRANSLATE_EN_VI", "TRANSLATE_VI_EN")) {
            assertThat(
                            validator.validateUnit(
                                    standaloneCategoryUnit(
                                            "VOCABULARY", mode, "Word", twoOptions(null)),
                                    validMedia()))
                    .contains("V-14");
            assertThat(
                            validator.validateUnit(
                                    standaloneCategoryUnit("VOCABULARY", mode, "Word", four),
                                    validMedia()))
                    .isEmpty();
        }
    }

    private RawUnit p3TwoSpeakerValidUnit() {
        String twoSpeakers =
                "{\"segments\":[{\"type\":\"speech\",\"speaker\":\"W-Am\",\"text\":\"Hi\"},{\"type\":\"speech\",\"speaker\":\"M-Cn\",\"text\":\"Hello\"}]}";
        return p3Unit(twoSpeakers, 3, "AFTER_SUBMIT");
    }

    private static RawUnit replaceFirstQuestionPrompt(RawUnit unit, String newPrompt) {
        RawQuestion q = unit.questions().get(0);
        List<RawQuestion> questions = new ArrayList<>(unit.questions());
        questions.set(
                0,
                new RawQuestion(
                        q.questionId(),
                        q.revisionId(),
                        q.category(),
                        q.partNumber(),
                        q.groupId(),
                        q.groupPosition(),
                        q.questionTypeCode(),
                        q.practiceMode(),
                        q.difficulty(),
                        q.questionKind(),
                        q.optionOrder(),
                        q.blankKey(),
                        newPrompt,
                        q.insertSentence(),
                        q.promptSpeaker(),
                        q.promptTranscript(),
                        q.explanation(),
                        q.refs(),
                        q.evidence(),
                        q.visible(),
                        q.topicIds(),
                        q.wordSenseIds(),
                        q.attributedTopicId(),
                        q.options(),
                        q.materials()));
        return new RawUnit(unit.unitId(), unit.group(), questions);
    }

    private static RawQuestion standaloneToeicQuestion(
            int part, String prompt, List<RawMaterial> materials) {
        return new RawQuestion(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TOEIC",
                part,
                null,
                null,
                "SINGLE_CHOICE",
                "STANDARD",
                "MEDIUM",
                "STANDARD",
                "FIXED",
                null,
                prompt,
                null,
                null,
                null,
                "Exp",
                List.of(),
                List.of(),
                true,
                Set.of(),
                Set.of(),
                null,
                List.of(
                        new RawOption(UUID.randomUUID(), 1, "A", null, true),
                        new RawOption(UUID.randomUUID(), 2, "B", null, false),
                        new RawOption(UUID.randomUUID(), 3, "C", null, false),
                        new RawOption(UUID.randomUUID(), 4, "D", null, false)),
                materials);
    }

    private static RawUnit standaloneCategoryUnit(
            String category, String mode, String prompt, List<RawOption> options) {
        UUID qId = UUID.randomUUID();
        return new RawUnit(
                qId,
                null,
                List.of(
                        new RawQuestion(
                                qId,
                                UUID.randomUUID(),
                                category,
                                null,
                                null,
                                null,
                                "SINGLE_CHOICE",
                                mode,
                                "MEDIUM",
                                null,
                                "FIXED",
                                null,
                                prompt,
                                null,
                                null,
                                null,
                                "Exp",
                                List.of(),
                                List.of(),
                                true,
                                "GRAMMAR".equals(category) ? Set.of(UUID.randomUUID()) : Set.of(),
                                Set.of(),
                                null,
                                options,
                                List.of())));
    }

    private static List<RawOption> twoOptions(String speaker) {
        return List.of(
                new RawOption(UUID.randomUUID(), 1, "Yes", speaker, true),
                new RawOption(UUID.randomUUID(), 2, "No", speaker, false));
    }

    private List<String> violationsWithFirst(
            RawUnit unit, List<RawOption> options, List<RawMaterial> materials) {
        RawQuestion q = unit.questions().get(0);
        List<RawQuestion> questions = new ArrayList<>(unit.questions());
        questions.set(
                0,
                new RawQuestion(
                        q.questionId(),
                        q.revisionId(),
                        q.category(),
                        q.partNumber(),
                        q.groupId(),
                        q.groupPosition(),
                        q.questionTypeCode(),
                        q.practiceMode(),
                        q.difficulty(),
                        q.questionKind(),
                        q.optionOrder(),
                        q.blankKey(),
                        q.prompt(),
                        q.insertSentence(),
                        q.promptSpeaker(),
                        q.promptTranscript(),
                        q.explanation(),
                        q.refs(),
                        q.evidence(),
                        q.visible(),
                        q.topicIds(),
                        q.wordSenseIds(),
                        q.attributedTopicId(),
                        options,
                        materials));
        return validator.validateUnit(
                new RawUnit(unit.unitId(), unit.group(), questions), validMedia());
    }
}
