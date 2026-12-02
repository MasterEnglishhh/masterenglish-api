package com.masterenglish.api.modules.practice.repository;

import com.masterenglish.api.modules.practice.entity.Question;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface QuestionRepository extends JpaRepository<Question, UUID> {
    interface MistakeSourceRow {
        UUID getQuestionId();

        UUID getGroupId();

        String getCategory();

        boolean getInCurrentGroup();
    }

    @Query(
            value =
                    "SELECT code FROM question_types WHERE code IN (:codes) AND enabled ORDER BY code FOR SHARE",
            nativeQuery = true)
    List<String> lockEnabledMistakeTypes(@Param("codes") Collection<String> codes);

    @Query(
            value =
                    "SELECT code FROM question_types WHERE code IN (:codes) AND enabled ORDER BY code",
            nativeQuery = true)
    List<String> findEnabledMistakeTypes(@Param("codes") Collection<String> codes);

    @Query(
            value =
                    """
        SELECT q.id AS questionId,q.group_id AS groupId,q.category,q.in_current_group AS inCurrentGroup
        FROM questions q
        WHERE q.id IN (:ids) OR (q.in_current_group AND q.group_id IN
          (SELECT x.group_id FROM questions x WHERE x.id IN (:ids) AND x.in_current_group))
        ORDER BY q.id
        """,
            nativeQuery = true)
    List<MistakeSourceRow> findMistakeSources(@Param("ids") Collection<UUID> ids);

    @Query(
            value =
                    "SELECT v.id FROM catalog_visible_items v WHERE v.id IN (:ids) ORDER BY v.id FOR SHARE OF v",
            nativeQuery = true)
    List<UUID> lockMistakeVisibleItems(@Param("ids") Collection<UUID> ids);

    interface PickedQuestion {
        UUID getQuestionId();

        UUID getTopicId();
    }

    /**
     * Picks distinct published, non-archived questions for the topics. Each question appears once,
     * under one of its requested topics. The projection must match the current published revision.
     */
    @Query(
            value =
                    """
                    SELECT picked.question_id AS questionId, picked.topic_id AS topicId FROM (
                        SELECT DISTINCT ON (q.id) q.id AS question_id, qt.topic_id AS topic_id
                        FROM questions q
                        JOIN catalog_visible_items ci ON ci.id = q.id
                            AND ci.published_revision_id = q.published_revision_id
                        JOIN question_topics qt ON qt.question_id = q.id
                        WHERE q.category = 'GRAMMAR' AND qt.topic_id IN (:topicIds)
                            AND (q.group_id IS NULL OR NOT q.in_current_group)
                        ORDER BY q.id, random()
                    ) picked
                    ORDER BY random()
                    LIMIT :limit
                    """,
            nativeQuery = true)
    List<PickedQuestion> pickQuestions(
            @Param("topicIds") Collection<UUID> topicIds, @Param("limit") int limit);

    @Query(
            value =
                    """
                    SELECT count(DISTINCT q.id) FROM questions q
                    JOIN catalog_visible_items ci ON ci.id = q.id
                        AND ci.published_revision_id = q.published_revision_id
                    JOIN question_topics qt ON qt.question_id = q.id
                    WHERE q.category = 'GRAMMAR' AND qt.topic_id = :topicId
                        AND (q.group_id IS NULL OR NOT q.in_current_group)
                    """,
            nativeQuery = true)
    long countVisibleByTopicId(@Param("topicId") UUID topicId);

    interface SealGroupRow {
        UUID getGroupId();

        UUID getRevisionId();

        String getCategory();

        Integer getPartNumber();

        String getGroupType();

        String getTitle();

        boolean getVisible();
    }

    interface SealQuestionRow {
        UUID getQuestionId();

        boolean getInCurrentGroup();

        UUID getRevisionId();

        String getCategory();

        Integer getPartNumber();

        UUID getGroupId();

        Integer getGroupPosition();

        String getQuestionTypeCode();

        String getPracticeMode();

        String getDifficulty();

        String getQuestionKind();

        String getOptionOrder();

        String getBlankKey();

        String getPrompt();

        String getInsertSentence();

        String getPromptSpeaker();

        String getPromptTranscript();

        String getExplanation();

        String getRefsJson();

        String getEvidenceJson();

        boolean getVisible();

        UUID[] getTopicIds();

        UUID[] getWordSenseIds();

        String getOptionsJson();
    }

    interface SealMaterialRow {
        String getOwnerKind();

        UUID getOwnerId();

        String getMaterialKey();

        String getMaterialType();

        String getVisibility();

        int getPosition();

        UUID getMediaAssetId();

        String getBodyJson();
    }

    interface ToeicUnitRow {
        UUID getUnitId();

        boolean getGrouped();

        int getPartNumber();

        int getSize();

        boolean getAllVisible();

        boolean getDifficultyMatches();
    }

    interface GrammarCandidateRow {
        UUID getQuestionId();

        UUID[] getTopicIds();
    }

    @Query(
            value =
                    """
                    SELECT g.id AS groupId, g.published_revision_id AS revisionId,
                           g.category AS category, g.part_number AS partNumber,
                           g.group_type AS groupType, g.title AS title,
                           (vg.id IS NOT NULL) AS visible
                    FROM question_groups g
                    LEFT JOIN catalog_visible_items vg
                        ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                    WHERE g.id IN (:groupIds)
                    ORDER BY g.id
                    FOR SHARE OF g
                    """,
            nativeQuery = true)
    List<SealGroupRow> findSealGroups(@Param("groupIds") Collection<UUID> groupIds);

    @Query(
            value =
                    """
                    SELECT g.id AS groupId, g.published_revision_id AS revisionId,
                           g.category AS category, g.part_number AS partNumber,
                           g.group_type AS groupType, g.title AS title,
                           (vg.id IS NOT NULL) AS visible
                    FROM question_groups g
                    LEFT JOIN catalog_visible_items vg
                        ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                    WHERE g.id IN (:groupIds)
                    ORDER BY g.id
                    """,
            nativeQuery = true)
    List<SealGroupRow> findCandidateSealGroups(@Param("groupIds") Collection<UUID> groupIds);

    @Query(
            value =
                    """
                    SELECT q.id AS questionId, q.in_current_group AS inCurrentGroup, q.published_revision_id AS revisionId,
                           q.category AS category, q.part_number AS partNumber,
                           q.group_id AS groupId, q.group_position AS groupPosition,
                           q.question_type_code AS questionTypeCode, q.practice_mode AS practiceMode,
                           q.difficulty AS difficulty, q.question_kind AS questionKind,
                           q.option_order AS optionOrder, q.blank_key AS blankKey,
                           q.prompt AS prompt, q.insert_sentence AS insertSentence,
                           q.prompt_speaker AS promptSpeaker, q.prompt_transcript AS promptTranscript,
                           q.explanation AS explanation, q.refs::text AS refsJson,
                           q.evidence::text AS evidenceJson, (vq.id IS NOT NULL) AS visible,
                           ARRAY(SELECT qt.topic_id FROM question_topics qt
                                 WHERE qt.question_id = q.id ORDER BY qt.topic_id) AS topicIds,
                           ARRAY(SELECT qw.word_sense_id FROM question_words qw
                                 WHERE qw.question_id = q.id ORDER BY qw.word_sense_id) AS wordSenseIds,
                           (SELECT json_agg(json_build_object(
                                'id', o.id, 'position', o.position, 'body', o.body,
                                'speaker', o.speaker, 'correct', o.is_correct) ORDER BY o.position)
                            FROM question_options o WHERE o.question_id = q.id)::text AS optionsJson
                    FROM questions q
                    LEFT JOIN catalog_visible_items vq
                        ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                    WHERE q.id IN (:questionIds) OR q.group_id IN (:groupIds)
                    ORDER BY q.id
                    FOR SHARE OF q
                    """,
            nativeQuery = true)
    List<SealQuestionRow> findSealQuestions(
            @Param("questionIds") Collection<UUID> questionIds,
            @Param("groupIds") Collection<UUID> groupIds);

    @Query(
            value =
                    """
                    SELECT q.id AS questionId, q.in_current_group AS inCurrentGroup, q.published_revision_id AS revisionId,
                           q.category AS category, q.part_number AS partNumber,
                           q.group_id AS groupId, q.group_position AS groupPosition,
                           q.question_type_code AS questionTypeCode, q.practice_mode AS practiceMode,
                           q.difficulty AS difficulty, q.question_kind AS questionKind,
                           q.option_order AS optionOrder, q.blank_key AS blankKey,
                           q.prompt AS prompt, q.insert_sentence AS insertSentence,
                           q.prompt_speaker AS promptSpeaker, q.prompt_transcript AS promptTranscript,
                           q.explanation AS explanation, q.refs::text AS refsJson,
                           q.evidence::text AS evidenceJson, (vq.id IS NOT NULL) AS visible,
                           ARRAY(SELECT qt.topic_id FROM question_topics qt
                                 WHERE qt.question_id = q.id ORDER BY qt.topic_id) AS topicIds,
                           ARRAY(SELECT qw.word_sense_id FROM question_words qw
                                 WHERE qw.question_id = q.id ORDER BY qw.word_sense_id) AS wordSenseIds,
                           (SELECT json_agg(json_build_object(
                                'id', o.id, 'position', o.position, 'body', o.body,
                                'speaker', o.speaker, 'correct', o.is_correct) ORDER BY o.position)
                            FROM question_options o WHERE o.question_id = q.id)::text AS optionsJson
                    FROM questions q
                    LEFT JOIN catalog_visible_items vq
                        ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                    WHERE q.id IN (:questionIds) OR q.group_id IN (:groupIds)
                    ORDER BY q.id
                    """,
            nativeQuery = true)
    List<SealQuestionRow> findCandidateSealQuestions(
            @Param("questionIds") Collection<UUID> questionIds,
            @Param("groupIds") Collection<UUID> groupIds);

    @Query(
            value =
                    """
                    SELECT 'GROUP' AS ownerKind, m.group_id AS ownerId, m.document_key AS materialKey,
                           m.material_type AS materialType, m.visibility AS visibility,
                           m.position AS position, m.media_id AS mediaAssetId, m.body::text AS bodyJson
                    FROM group_materials m WHERE m.group_id IN (:groupIds)
                    UNION ALL
                    SELECT 'QUESTION', m.question_id, m.document_key, m.material_type, m.visibility,
                           m.position, m.media_id, m.body::text
                    FROM question_materials m WHERE m.question_id IN (:questionIds)
                    ORDER BY 1, 2, 6
                    """,
            nativeQuery = true)
    List<SealMaterialRow> findSealMaterials(
            @Param("groupIds") Collection<UUID> groupIds,
            @Param("questionIds") Collection<UUID> questionIds);

    // Keep group/question visibility rule in sync with PracticeSetRepository.findCatalogPage.
    // shortcut: loads all candidates into memory; add DB sampling when bank > 50k questions (O3).
    @Query(
            value =
                    """
                    SELECT COALESCE(q.group_id, q.id) AS unitId,
                           (q.group_id IS NOT NULL) AS grouped,
                           min(q.part_number) AS partNumber,
                           count(*) AS size,
                           bool_and(vq.id IS NOT NULL
                                    AND (q.group_id IS NULL OR vg.id IS NOT NULL)) AS allVisible,
                           bool_and(CAST(:difficulty AS varchar) IS NULL
                                    OR q.difficulty = CAST(:difficulty AS varchar)) AS difficultyMatches
                    FROM questions q
                    LEFT JOIN question_groups g ON g.id = q.group_id
                    LEFT JOIN catalog_visible_items vg
                        ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                    LEFT JOIN catalog_visible_items vq
                        ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                    WHERE q.category = 'TOEIC' AND q.part_number IN (:parts)
                    GROUP BY COALESCE(q.group_id, q.id), (q.group_id IS NOT NULL)
                    """,
            nativeQuery = true)
    List<ToeicUnitRow> findToeicUnits(
            @Param("parts") Collection<Integer> parts, @Param("difficulty") String difficulty);

    // shortcut: loads all candidates into memory; add DB sampling when bank > 50k questions (O3).
    @Query(
            value =
                    """
                    SELECT DISTINCT q.id AS questionId
                    FROM questions q
                    JOIN catalog_visible_items vq
                        ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                    JOIN question_words qw ON qw.question_id = q.id
                    JOIN catalog_visible_senses s ON s.word_sense_id = qw.word_sense_id
                    WHERE q.category = 'VOCABULARY'
                      AND q.group_id IS NULL
                      AND ((CAST(:deckId AS uuid) IS NOT NULL
                            AND qw.word_sense_id IN (
                                SELECT ds.word_sense_id FROM catalog_visible_deck_senses ds
                                WHERE ds.deck_id = CAST(:deckId AS uuid)))
                           OR qw.word_sense_id IN (:senseIds))
                    """,
            nativeQuery = true)
    List<UUID> findVocabularyCandidates(
            @Param("deckId") UUID deckId, @Param("senseIds") Collection<UUID> senseIds);

    // shortcut: loads all candidates into memory; add DB sampling when bank > 50k questions (O3).
    @Query(
            value =
                    """
                    SELECT q.id AS questionId,
                           ARRAY(SELECT qt2.topic_id FROM question_topics qt2
                                 WHERE qt2.question_id = q.id) AS topicIds
                    FROM questions q
                    JOIN catalog_visible_items vq
                        ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                    WHERE q.category = 'GRAMMAR'
                      AND q.group_id IS NULL
                      AND EXISTS (SELECT 1 FROM question_topics qt
                                  WHERE qt.question_id = q.id AND qt.topic_id IN (:topicIds))
                    """,
            nativeQuery = true)
    List<GrammarCandidateRow> findGrammarCandidates(@Param("topicIds") Collection<UUID> topicIds);

    @Query(
            value =
                    "SELECT EXISTS (SELECT 1 FROM question_types WHERE code = :code AND enabled = TRUE)",
            nativeQuery = true)
    boolean isEnabledQuestionType(@Param("code") String code);

    List<Question> findByGroupIdOrderByGroupPositionAsc(UUID groupId);

    boolean existsByGroupIdAndGroupPositionAndIdNot(UUID groupId, Integer groupPosition, UUID id);

    boolean existsByGroupIdAndBlankKeyAndIdNot(UUID groupId, String blankKey, UUID id);

    List<Question> findByGroupId(UUID groupId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT q FROM Question q WHERE q.id=:id")
    java.util.Optional<Question> findByIdForUpdate(@Param("id") UUID id);
}
