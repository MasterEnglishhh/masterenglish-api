package com.masterenglish.api.modules.practice.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.TestcontainersConfiguration;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealGroup;
import com.masterenglish.api.common.events.PracticeEvents.SealQuestion;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.TopicSeal;
import com.masterenglish.api.infrastructure.runner.LocalM05SeedRunner;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PrepareSealTests {

    static final UUID SEED_USER = UUID.fromString("e5000000-0001-4000-8000-000000000001");
    static final UUID T01 = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    static final UUID WS01 = UUID.fromString("e5000000-0042-4000-8000-000000000001");
    static final UUID S01 = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    static final UUID S02 = UUID.fromString("e5000000-0030-4000-8000-000000000002");
    static final UUID S03 = UUID.fromString("e5000000-0030-4000-8000-000000000003");
    static final UUID Q01 = UUID.fromString("e5000000-0010-4000-8000-000000000001");
    static final UUID Q01_CORRECT = UUID.fromString("e5000000-0012-4000-8000-000000000103");
    static final UUID Q03 = UUID.fromString("e5000000-0010-4000-8000-000000000003");
    static final UUID Q31 = UUID.fromString("e5000000-0010-4000-8000-000000000031");
    static final UUID G01 = UUID.fromString("e5000000-0020-4000-8000-000000000001");
    static final UUID G03 = UUID.fromString("e5000000-0020-4000-8000-000000000003");
    static final UUID G04 = UUID.fromString("e5000000-0020-4000-8000-000000000004");
    static final UUID G05 = UUID.fromString("e5000000-0020-4000-8000-000000000005");

    @Autowired private Flyway flyway;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PracticeEvents practiceEvents;
    @Autowired private TransactionTemplate txTemplate;

    @BeforeEach
    void seed() {
        LocalM05SeedRunner.seedFlyway(flyway).migrate();
    }

    @AfterEach
    void restoreArchivedGroups() {
        jdbc.update(
                "UPDATE content_items SET is_archived = FALSE, archived_at = NULL WHERE id IN (?, ?)",
                G04,
                G05);
    }

    @Test
    void fixedSetS01ReturnsOrderedSource() {
        SealSource source =
                txTemplate.execute(
                        s ->
                                practiceEvents.prepareSeal(
                                        UUID.randomUUID(), new PracticeSetSeal(S01)));

        assertThat(source.practiceSetId()).isEqualTo(S01);
        assertThat(source.category()).isEqualTo("TOEIC");
        assertThat(source.questions()).hasSize(24);
        assertThat(source.groups()).hasSize(5);

        for (int i = 0; i < 24; i++) {
            assertThat(source.questions().get(i).displayNumber()).isEqualTo(i + 1);
        }

        SealQuestion q01 = source.questions().get(0);
        assertThat(q01.questionId()).isEqualTo(Q01);
        assertThat(q01.correctSourceOptionId()).isEqualTo(Q01_CORRECT);

        SealGroup g03 =
                source.groups().stream()
                        .filter(g -> g.groupId().equals(G03))
                        .findFirst()
                        .orElseThrow();
        assertThat(g03.blankDisplayNumbers())
                .containsExactlyInAnyOrderEntriesOf(Map.of("b1", 14, "b2", 15, "b3", 16, "b4", 17));
    }

    @Test
    void privatePartsPresentForResults() {
        SealSource source =
                txTemplate.execute(
                        s ->
                                practiceEvents.prepareSeal(
                                        UUID.randomUUID(), new PracticeSetSeal(S01)));

        SealGroup g01 =
                source.groups().stream()
                        .filter(g -> g.groupId().equals(G01))
                        .findFirst()
                        .orElseThrow();
        assertThat(g01.speakerCount()).isEqualTo(3);
        assertThat(g01.materials())
                .anySatisfy(
                        m -> {
                            assertThat(m.materialType()).isEqualTo("TRANSCRIPT");
                            assertThat(m.visibility()).isEqualTo("AFTER_SUBMIT");
                        });

        SealQuestion q01 =
                source.questions().stream()
                        .filter(q -> q.questionId().equals(Q01))
                        .findFirst()
                        .orElseThrow();
        assertThat(q01.optionDisplay()).isEqualTo("LABEL_ONLY");
        assertThat(q01.options()).allSatisfy(o -> assertThat(o.body()).isNotBlank());

        SealQuestion q03 =
                source.questions().stream()
                        .filter(q -> q.questionId().equals(Q03))
                        .findFirst()
                        .orElseThrow();
        assertThat(q03.promptTranscript()).isNotNull();
        assertThat(q03.promptTranscript().speaker()).isEqualTo("W-Br");
        assertThat(q03.promptTranscript().text()).isNotBlank();
    }

    @Test
    void dynamicGrammarS03UsesD9() {
        UUID reqId = UUID.fromString("99999999-9999-4999-8999-999999999999");
        SealSource first =
                txTemplate.execute(
                        s -> practiceEvents.prepareSeal(reqId, new PracticeSetSeal(S03)));
        SealSource second =
                txTemplate.execute(
                        s -> practiceEvents.prepareSeal(reqId, new PracticeSetSeal(S03)));

        assertThat(first.questions()).hasSize(3);
        assertThat(first.questions().stream().map(SealQuestion::questionId).toList())
                .isEqualTo(second.questions().stream().map(SealQuestion::questionId).toList());
        assertThat(first.questions())
                .allSatisfy(q -> assertThat(q.attributedTopicId()).isNotNull());
    }

    @Test
    void vocabularyS02() {
        SealSource source =
                txTemplate.execute(
                        s ->
                                practiceEvents.prepareSeal(
                                        UUID.randomUUID(), new PracticeSetSeal(S02)));

        assertThat(source.category()).isEqualTo("VOCABULARY");
        assertThat(source.questions()).hasSize(3);
        SealQuestion q31 =
                source.questions().stream()
                        .filter(q -> q.questionId().equals(Q31))
                        .findFirst()
                        .orElseThrow();
        assertThat(q31.materials())
                .anySatisfy(m -> assertThat(m.materialType()).isEqualTo("AUDIO"));
    }

    @Test
    void requiresTransaction() {
        assertThatThrownBy(
                        () ->
                                practiceEvents.prepareSeal(
                                        UUID.randomUUID(), new PracticeSetSeal(S01)))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void hiddenSetIs404() {
        UUID missing = UUID.fromString("e5000000-0030-4000-8000-000000000099");
        assertThatThrownBy(
                        () ->
                                txTemplate.execute(
                                        s ->
                                                practiceEvents.prepareSeal(
                                                        UUID.randomUUID(),
                                                        new PracticeSetSeal(missing))))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
    }

    @Test
    void archivedGroupInFixedSetReportsInsufficientQuestions() {
        jdbc.update(
                "UPDATE content_items SET is_archived = TRUE, archived_at = CURRENT_TIMESTAMP WHERE id = ?",
                G04);
        assertThatThrownBy(
                        () ->
                                txTemplate.execute(
                                        s ->
                                                practiceEvents.prepareSeal(
                                                        UUID.randomUUID(),
                                                        new PracticeSetSeal(S01))))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.INSUFFICIENT_QUESTIONS);
                            assertThat(be.getDetails())
                                    .containsEntry("requestedCount", 24)
                                    .containsEntry("availableCount", 22);
                        });
    }

    @Test
    void dynamicToeicUsesC2AndRespectsDifficulty() {
        UUID dynSetId =
                insertPublishedPracticeSet(
                        "TOEIC",
                        "Dynamic TOEIC P1+P3",
                        "DYNAMIC",
                        "{\"questionCount\":5,\"partNumbers\":[1,3],\"difficulty\":\"MEDIUM\"}",
                        null,
                        null);
        try {
            SealSource source =
                    txTemplate.execute(
                            s ->
                                    practiceEvents.prepareSeal(
                                            UUID.fromString("12121212-1212-4121-8121-121212121212"),
                                            new PracticeSetSeal(dynSetId)));
            assertThat(source.category()).isEqualTo("TOEIC");
            assertThat(source.questions()).hasSize(5);
            assertThat(source.groups()).hasSize(1);
            assertThat(source.questions().stream().map(SealQuestion::partNumber).toList())
                    .containsExactly(1, 1, 3, 3, 3);
        } finally {
            archiveContentItem(dynSetId);
        }
    }

    @Test
    void dynamicToeicSkipsArchivedGroupAndFillsFromOtherParts() {
        UUID dynSetId =
                insertPublishedPracticeSet(
                        "TOEIC",
                        "Dynamic TOEIC P3+P5+P7",
                        "DYNAMIC",
                        "{\"questionCount\":5,\"partNumbers\":[3,5,7]}",
                        null,
                        null);
        archiveContentItem(G04);
        archiveContentItem(G05);
        try {
            // Request id hashes G04 < G01 < all Part 5 questions, so Round 2 picks G01 after
            // excluding archived G04/G05.
            UUID requestId = UUID.fromString("00000017-1111-4111-8111-111111111111");
            SealSource source =
                    txTemplate.execute(
                            s ->
                                    practiceEvents.prepareSeal(
                                            requestId, new PracticeSetSeal(dynSetId)));
            assertThat(source.questions()).hasSize(5);
            assertThat(source.groups()).extracting(SealGroup::groupId).containsExactly(G01);
            assertThat(source.questions().stream().map(SealQuestion::partNumber).toList())
                    .containsExactly(3, 3, 3, 5, 5);
        } finally {
            archiveContentItem(dynSetId);
        }
    }

    @Test
    void dynamicToeicEmptyPartNumbersFailsFastWithoutSqlSyntaxError() {
        UUID badSetId =
                insertPublishedPracticeSet(
                        "TOEIC",
                        "Dynamic TOEIC empty parts",
                        "DYNAMIC",
                        "{\"questionCount\":5,\"partNumbers\":[]}",
                        null,
                        null);
        try {
            assertThatThrownBy(
                            () ->
                                    txTemplate.execute(
                                            s ->
                                                    practiceEvents.prepareSeal(
                                                            UUID.randomUUID(),
                                                            new PracticeSetSeal(badSetId))))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            archiveContentItem(badSetId);
        }
    }

    @Test
    void dynamicVocabularySupportsWordSenseIdsAndDeckIdAndRejectsBoth() {
        UUID senseSetId =
                insertPublishedPracticeSet(
                        "VOCABULARY",
                        "Dynamic Vocab by sense",
                        "DYNAMIC",
                        "{\"questionCount\":3,\"wordSenseIds\":[\"" + WS01 + "\"]}",
                        null,
                        null);
        UUID deckId = insertPublishedDeckWithSense(WS01);
        UUID deckSetId =
                insertPublishedPracticeSet(
                        "VOCABULARY",
                        "Dynamic Vocab by deck",
                        "DYNAMIC",
                        "{\"questionCount\":3}",
                        deckId,
                        null);
        UUID bothSetId =
                insertPublishedPracticeSet(
                        "VOCABULARY",
                        "Dynamic Vocab invalid both",
                        "DYNAMIC",
                        "{\"questionCount\":3,\"wordSenseIds\":[\"" + WS01 + "\"]}",
                        deckId,
                        null);
        try {
            SealSource bySense =
                    txTemplate.execute(
                            s ->
                                    practiceEvents.prepareSeal(
                                            UUID.randomUUID(), new PracticeSetSeal(senseSetId)));
            assertThat(bySense.category()).isEqualTo("VOCABULARY");
            assertThat(bySense.questions()).hasSize(3);

            SealSource byDeck =
                    txTemplate.execute(
                            s ->
                                    practiceEvents.prepareSeal(
                                            UUID.randomUUID(), new PracticeSetSeal(deckSetId)));
            assertThat(byDeck.category()).isEqualTo("VOCABULARY");
            assertThat(byDeck.questions()).hasSize(3);

            assertThatThrownBy(
                            () ->
                                    txTemplate.execute(
                                            s ->
                                                    practiceEvents.prepareSeal(
                                                            UUID.randomUUID(),
                                                            new PracticeSetSeal(bothSetId))))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            archiveContentItem(senseSetId);
            archiveContentItem(deckSetId);
            archiveContentItem(bothSetId);
            archiveContentItem(deckId);
        }
    }

    @Test
    void topicSealLoadsGrammarAndRejectsHiddenOrEmptyTopics() {
        SealSource source =
                txTemplate.execute(
                        s ->
                                practiceEvents.prepareSeal(
                                        UUID.fromString("34343434-3434-4343-8343-343434343434"),
                                        new TopicSeal(List.of(T01), 3)));
        assertThat(source.practiceSetId()).isNull();
        assertThat(source.sourceRevisionId()).isNull();
        assertThat(source.category()).isEqualTo("GRAMMAR");
        assertThat(source.questions()).hasSize(3);
        assertThat(source.questions())
                .allSatisfy(q -> assertThat(q.attributedTopicId()).isEqualTo(T01));

        UUID hiddenTopic = UUID.randomUUID();
        assertThatThrownBy(
                        () ->
                                txTemplate.execute(
                                        s ->
                                                practiceEvents.prepareSeal(
                                                        UUID.randomUUID(),
                                                        new TopicSeal(
                                                                List.of(T01, hiddenTopic), 3))))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex ->
                                assertThat(((BusinessException) ex).getErrorCode())
                                        .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));

        assertThatThrownBy(
                        () ->
                                txTemplate.execute(
                                        s ->
                                                practiceEvents.prepareSeal(
                                                        UUID.randomUUID(),
                                                        new TopicSeal(List.of(), 3))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void fixedSetWithGenericVocabularyGroupSeals() {
        UUID groupId = UUID.randomUUID();
        UUID questionId = UUID.randomUUID();
        insertPublishedVocabularyGroup(groupId, questionId, WS01);
        UUID setId =
                insertPublishedPracticeSet(
                        "VOCABULARY", "Fixed vocab with group", "FIXED", "{}", null, null);
        jdbc.update(
                "INSERT INTO set_items (id, set_id, position, group_id) VALUES (?, ?, 1, ?)",
                UUID.randomUUID(),
                setId,
                groupId);
        try {
            SealSource source =
                    txTemplate.execute(
                            s ->
                                    practiceEvents.prepareSeal(
                                            UUID.randomUUID(), new PracticeSetSeal(setId)));
            assertThat(source.groups()).hasSize(1);
            SealGroup group = source.groups().get(0);
            assertThat(group.groupId()).isEqualTo(groupId);
            assertThat(group.groupType()).isEqualTo("GENERAL");
            assertThat(group.partNumber()).isNull();
            assertThat(source.questions()).hasSize(1);
            assertThat(source.questions().get(0).groupId()).isEqualTo(groupId);
        } finally {
            archiveContentItem(setId);
            archiveContentItem(questionId);
            archiveContentItem(groupId);
        }
    }

    @Test
    void dynamicVocabularyNeverPicksQuestionsInsideGroups() {
        UUID groupId = UUID.randomUUID();
        UUID groupedQuestionId = UUID.randomUUID();
        int standalone = countVisibleStandaloneVocabulary(WS01);
        insertPublishedVocabularyGroup(groupId, groupedQuestionId, WS01);
        UUID setId =
                insertPublishedPracticeSet(
                        "VOCABULARY",
                        "Dynamic vocab skips groups",
                        "DYNAMIC",
                        "{\"questionCount\":"
                                + standalone
                                + ",\"wordSenseIds\":[\""
                                + WS01
                                + "\"]}",
                        null,
                        null);
        try {
            // Fixed request ids keep the run repeatable; the grouped question sorts into the top N
            // for most of them, so the old query fails on at least one.
            for (int i = 1; i <= 8; i++) {
                UUID requestId = UUID.fromString(String.format("00000060-0000-4000-8000-%012d", i));
                SealSource source =
                        txTemplate.execute(
                                s ->
                                        practiceEvents.prepareSeal(
                                                requestId, new PracticeSetSeal(setId)));
                assertThat(source.questions()).hasSize(standalone);
                assertThat(source.questions()).allMatch(q -> q.groupId() == null);
            }
        } finally {
            archiveContentItem(setId);
            archiveContentItem(groupedQuestionId);
            archiveContentItem(groupId);
        }
    }

    private void insertPublishedVocabularyGroup(UUID groupId, UUID questionId, UUID senseId) {
        UUID groupRevId = publishContentItem(groupId, "QUESTION_GROUP");
        jdbc.update(
                "INSERT INTO question_groups (id, published_revision_id, category, part_number, title, group_type)"
                        + " VALUES (?, ?, 'VOCABULARY', NULL, 'Generic vocabulary passage', 'GENERAL')",
                groupId,
                groupRevId);
        UUID questionRevId = publishContentItem(questionId, "QUESTION");
        jdbc.update(
                "INSERT INTO questions (id, published_revision_id, category, prompt, explanation, group_id, group_position)"
                        + " VALUES (?, ?, 'VOCABULARY', 'Pick the word.', 'Explanation.', ?, 1)",
                questionId,
                questionRevId,
                groupId);
        jdbc.update(
                "INSERT INTO question_options (id, question_id, position, body, is_correct)"
                        + " VALUES (?, ?, 1, 'yes', TRUE), (?, ?, 2, 'no', FALSE)",
                UUID.randomUUID(),
                questionId,
                UUID.randomUUID(),
                questionId);
        jdbc.update(
                "INSERT INTO question_words (question_id, word_sense_id) VALUES (?, ?)",
                questionId,
                senseId);
    }

    private UUID publishContentItem(UUID itemId, String contentType) {
        UUID revId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, ?, ?)",
                itemId,
                contentType,
                SEED_USER);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)",
                revId,
                itemId,
                SEED_USER,
                SEED_USER);
        jdbc.update(
                "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                revId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?", revId, itemId);
        return revId;
    }

    private int countVisibleStandaloneVocabulary(UUID senseId) {
        return jdbc.queryForObject(
                "SELECT count(DISTINCT q.id) FROM questions q"
                        + " JOIN catalog_visible_items ci"
                        + " ON ci.id = q.id AND ci.published_revision_id = q.published_revision_id"
                        + " JOIN question_words qw ON qw.question_id = q.id"
                        + " WHERE q.category = 'VOCABULARY' AND q.group_id IS NULL"
                        + " AND qw.word_sense_id = ?",
                Integer.class,
                senseId);
    }

    private UUID insertPublishedPracticeSet(
            String category,
            String title,
            String selectionMode,
            String selectionConfigJson,
            UUID deckId,
            UUID topicId) {
        UUID setId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'PRACTICE_SET', ?)",
                setId,
                SEED_USER);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)",
                revId,
                setId,
                SEED_USER,
                SEED_USER);
        jdbc.update(
                "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                revId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?", revId, setId);
        jdbc.update(
                "INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config, deck_id, topic_id)"
                        + " VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)",
                setId,
                revId,
                category,
                title,
                selectionMode,
                selectionConfigJson,
                deckId,
                topicId);
        return setId;
    }

    private UUID insertPublishedDeckWithSense(UUID senseId) {
        UUID deckId = UUID.randomUUID();
        UUID revId = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO content_items (id, content_type, created_by) VALUES (?, 'DECK', ?)",
                deckId,
                SEED_USER);
        jdbc.update(
                "INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at)"
                        + " VALUES (?, ?, 1, 1, '{}'::jsonb, 'APPROVED', ?, ?, CURRENT_TIMESTAMP)",
                revId,
                deckId,
                SEED_USER,
                SEED_USER);
        jdbc.update(
                "UPDATE content_revisions SET status = 'PUBLISHED', published_at = CURRENT_TIMESTAMP WHERE id = ?",
                revId);
        jdbc.update(
                "UPDATE content_items SET published_revision_id = ? WHERE id = ?", revId, deckId);
        jdbc.update(
                "INSERT INTO decks (id, published_revision_id, title, level) VALUES (?, ?, 'Seed test deck', 'B2')",
                deckId,
                revId);
        jdbc.update(
                "INSERT INTO deck_words (deck_id, word_sense_id, position) VALUES (?, ?, 1)",
                deckId,
                senseId);
        return deckId;
    }

    private void archiveContentItem(UUID id) {
        jdbc.update(
                "UPDATE content_items SET is_archived = TRUE, archived_at = CURRENT_TIMESTAMP WHERE id = ?",
                id);
    }
}
