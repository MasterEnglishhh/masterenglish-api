package com.masterenglish.api.modules.practice.repository;

import com.masterenglish.api.modules.practice.entity.PracticeSet;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PracticeSetRepository extends JpaRepository<PracticeSet, UUID> {

    interface CatalogSummaryRow {
        UUID getId();

        String getCategory();

        String getTitle();

        Integer getPartNumber();

        String getDifficulty();

        String getSelectionMode();

        Integer getTimeLimitSeconds();

        Integer getQuestionCount();

        int getGroupCount();
    }

    interface CatalogPageRow extends CatalogSummaryRow {
        long getTotalCount();
    }

    interface CatalogDetailRow extends CatalogSummaryRow {
        String getDescription();

        String getSelectionConfig();

        UUID getDeckId();
    }

    interface PartBreakdownRow {
        int getPartNumber();

        int getQuestionCount();

        int getGroupCount();
    }

    interface FixedSealVersionRow {
        UUID getSetId();

        UUID getSetRevisionId();

        String getCategory();

        Integer getSetPartNumber();

        String getSelectionMode();

        String getSelectionConfig();

        Integer getTimeLimitSeconds();

        UUID getTopicId();

        UUID getDeckId();

        int getSlotCount();

        boolean getAllVisible();

        String getChildSignature();

        String getSlotSpecs();
    }

    // Keep all_visible group/question rule in sync with QuestionRepository.findToeicUnits.
    @Query(
            value =
                    """
                    SELECT ps.id AS id, ps.category AS category, ps.title AS title,
                           ps.part_number AS partNumber, ps.difficulty AS difficulty,
                           ps.selection_mode AS selectionMode, ps.time_limit_seconds AS timeLimitSeconds,
                           CASE WHEN ps.selection_mode = 'FIXED' THEN COALESCE(c.question_count, 0)
                                ELSE (ps.selection_config->>'questionCount')::int END AS questionCount,
                           COALESCE(c.group_count, 0) AS groupCount,
                           count(*) OVER() AS totalCount
                    FROM practice_sets ps
                    JOIN catalog_visible_items ci
                        ON ci.id = ps.id AND ci.published_revision_id = ps.published_revision_id
                    LEFT JOIN LATERAL (
                        SELECT count(DISTINCT si.group_id) AS group_count,
                               count(COALESCE(qs.id, qg.id)) AS question_count,
                               bool_and(vq.id IS NOT NULL
                                        AND COALESCE(qs.category, qg.category) = ps.category
                                        AND (si.group_id IS NULL OR (vg.id IS NOT NULL AND g.category = 'TOEIC'))) AS all_visible
                        FROM set_items si
                        LEFT JOIN question_groups g ON g.id = si.group_id
                        LEFT JOIN catalog_visible_items vg
                            ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                        LEFT JOIN questions qs ON qs.id = si.question_id
                        LEFT JOIN questions qg ON qg.group_id = si.group_id AND qg.in_current_group
                        LEFT JOIN catalog_visible_items vq
                            ON vq.id = COALESCE(qs.id, qg.id)
                            AND vq.published_revision_id = COALESCE(qs.published_revision_id, qg.published_revision_id)
                        WHERE si.set_id = ps.id
                    ) c ON TRUE
                    WHERE (CAST(:category AS varchar) IS NULL OR ps.category = CAST(:category AS varchar))
                      AND (CAST(:deckId AS uuid) IS NULL OR (
                          ps.deck_id = :deckId AND EXISTS (
                              SELECT 1 FROM catalog_visible_items vd
                              WHERE vd.id = ps.deck_id AND vd.published_revision_id IS NOT NULL
                          )
                      ))
                      AND (CAST(:partMode AS varchar) = 'ANY'
                           OR (CAST(:partMode AS varchar) = 'MULTI' AND ps.part_number IS NULL)
                           OR (CAST(:partMode AS varchar) = 'EXACT' AND ps.part_number = :partNumber))
                      AND (CAST(:difficulty AS varchar) IS NULL OR ps.difficulty = CAST(:difficulty AS varchar))
                      AND (CAST(:pattern AS varchar) IS NULL OR ps.title ILIKE CAST(:pattern AS varchar) ESCAPE '\\')
                      AND (ps.selection_mode = 'DYNAMIC' OR COALESCE(c.all_visible, false))
                    ORDER BY ps.title, ps.id
                    LIMIT CAST(:limit AS integer) OFFSET :offset
                    """,
            nativeQuery = true)
    List<CatalogPageRow> findCatalogRows(
            @Param("category") String category,
            @Param("partMode") String partMode,
            @Param("partNumber") Integer partNumber,
            @Param("difficulty") String difficulty,
            @Param("pattern") String pattern,
            @Param("deckId") UUID deckId,
            @Param("limit") Integer limit,
            @Param("offset") long offset);

    @Query(
            value =
                    """
                    SELECT DISTINCT ps.part_number
                    FROM practice_sets ps
                    JOIN catalog_visible_items ci
                        ON ci.id = ps.id AND ci.published_revision_id = ps.published_revision_id
                    WHERE ps.category = 'TOEIC'
                      AND ps.part_number IN (:parts)
                      AND (
                          ps.selection_mode = 'DYNAMIC'
                          OR EXISTS (
                              SELECT 1
                              FROM set_items si
                              LEFT JOIN question_groups g ON g.id = si.group_id
                              LEFT JOIN catalog_visible_items vg
                                  ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                              LEFT JOIN questions qs ON qs.id = si.question_id
                              LEFT JOIN questions qg ON qg.group_id = si.group_id AND qg.in_current_group
                              LEFT JOIN catalog_visible_items vq
                                  ON vq.id = COALESCE(qs.id, qg.id)
                                  AND vq.published_revision_id = COALESCE(qs.published_revision_id, qg.published_revision_id)
                              WHERE si.set_id = ps.id
                              GROUP BY si.set_id
                              HAVING bool_and(
                                  vq.id IS NOT NULL
                                  AND COALESCE(qs.category, qg.category) = ps.category
                                  AND (si.group_id IS NULL OR (vg.id IS NOT NULL AND g.category = 'TOEIC'))
                              )
                          )
                      )
                    """,
            nativeQuery = true)
    List<Integer> findAvailableToeicParts(@Param("parts") Collection<Integer> parts);

    @Query(
            value =
                    """
                    SELECT count(*)
                    FROM practice_sets ps
                    JOIN catalog_visible_items ci
                        ON ci.id = ps.id AND ci.published_revision_id = ps.published_revision_id
                    WHERE (CAST(:category AS varchar) IS NULL OR ps.category = CAST(:category AS varchar))
                      AND (CAST(:deckId AS uuid) IS NULL OR (
                          ps.deck_id = :deckId AND EXISTS (
                              SELECT 1 FROM catalog_visible_items vd
                              WHERE vd.id = ps.deck_id AND vd.published_revision_id IS NOT NULL
                          )
                      ))
                      AND (CAST(:partMode AS varchar) = 'ANY'
                           OR (CAST(:partMode AS varchar) = 'MULTI' AND ps.part_number IS NULL)
                           OR (CAST(:partMode AS varchar) = 'EXACT' AND ps.part_number = :partNumber))
                      AND (CAST(:difficulty AS varchar) IS NULL OR ps.difficulty = CAST(:difficulty AS varchar))
                      AND (CAST(:pattern AS varchar) IS NULL OR ps.title ILIKE CAST(:pattern AS varchar) ESCAPE '\\')
                      AND (
                          ps.selection_mode = 'DYNAMIC'
                          OR (
                              EXISTS (SELECT 1 FROM set_items si WHERE si.set_id = ps.id)
                              AND NOT EXISTS (
                                  SELECT 1
                                  FROM set_items si
                                  WHERE si.set_id = ps.id
                                    AND si.question_id IS NOT NULL
                                    AND NOT EXISTS (
                                        SELECT 1
                                        FROM questions q
                                        JOIN catalog_visible_items vq
                                            ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                                        WHERE q.id = si.question_id AND q.category = ps.category
                                    )
                              )
                              AND NOT EXISTS (
                                  SELECT 1
                                  FROM set_items si
                                  WHERE si.set_id = ps.id
                                    AND si.group_id IS NOT NULL
                                    AND (
                                        NOT EXISTS (
                                            SELECT 1
                                            FROM question_groups g
                                            JOIN catalog_visible_items vg
                                                ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                                            WHERE g.id = si.group_id AND g.category = 'TOEIC'
                                        )
                                        OR NOT EXISTS (
                                            SELECT 1 FROM questions q WHERE q.group_id = si.group_id AND q.in_current_group
                                        )
                                        OR EXISTS (
                                            SELECT 1
                                            FROM questions q
                                            LEFT JOIN catalog_visible_items vq
                                                ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                                            WHERE q.group_id = si.group_id
                                              AND q.in_current_group AND (vq.id IS NULL OR q.category <> ps.category)
                                        )
                                    )
                              )
                          )
                      )
                    """,
            nativeQuery = true)
    long countCatalog(
            @Param("category") String category,
            @Param("partMode") String partMode,
            @Param("partNumber") Integer partNumber,
            @Param("difficulty") String difficulty,
            @Param("pattern") String pattern,
            @Param("deckId") UUID deckId);

    default Page<CatalogSummaryRow> findCatalogPage(
            String category,
            String partMode,
            Integer partNumber,
            String difficulty,
            String pattern,
            UUID deckId,
            Pageable pageable) {
        Integer limit = pageable.isPaged() ? pageable.getPageSize() : null;
        long offset = pageable.isPaged() ? pageable.getOffset() : 0L;
        List<CatalogPageRow> rows =
                findCatalogRows(
                        category, partMode, partNumber, difficulty, pattern, deckId, limit, offset);
        long total;
        if (rows.isEmpty()) {
            total =
                    pageable.isPaged() && pageable.getPageNumber() > 0
                            ? countCatalog(
                                    category, partMode, partNumber, difficulty, pattern, deckId)
                            : 0L;
        } else {
            total = rows.get(0).getTotalCount();
        }
        return new PageImpl<>(List.copyOf(rows), pageable, total);
    }

    // Keep all_visible group/question rule in sync with QuestionRepository.findToeicUnits.
    @Query(
            value =
                    """
                    SELECT ps.id AS id, ps.category AS category, ps.title AS title,
                           ps.description AS description, ps.part_number AS partNumber,
                           ps.difficulty AS difficulty, ps.selection_mode AS selectionMode,
                           ps.selection_config::text AS selectionConfig, ps.deck_id AS deckId,
                           ps.time_limit_seconds AS timeLimitSeconds,
                           CASE WHEN ps.selection_mode = 'FIXED' THEN COALESCE(c.question_count, 0)
                                ELSE (ps.selection_config->>'questionCount')::int END AS questionCount,
                           COALESCE(c.group_count, 0) AS groupCount
                    FROM practice_sets ps
                    JOIN catalog_visible_items ci
                        ON ci.id = ps.id AND ci.published_revision_id = ps.published_revision_id
                    LEFT JOIN LATERAL (
                        SELECT count(DISTINCT si.group_id) AS group_count,
                               count(COALESCE(qs.id, qg.id)) AS question_count,
                               bool_and(vq.id IS NOT NULL
                                        AND COALESCE(qs.category, qg.category) = ps.category
                                        AND (si.group_id IS NULL OR (vg.id IS NOT NULL AND g.category = 'TOEIC'))) AS all_visible
                        FROM set_items si
                        LEFT JOIN question_groups g ON g.id = si.group_id
                        LEFT JOIN catalog_visible_items vg
                            ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                        LEFT JOIN questions qs ON qs.id = si.question_id
                        LEFT JOIN questions qg ON qg.group_id = si.group_id AND qg.in_current_group
                        LEFT JOIN catalog_visible_items vq
                            ON vq.id = COALESCE(qs.id, qg.id)
                            AND vq.published_revision_id = COALESCE(qs.published_revision_id, qg.published_revision_id)
                        WHERE si.set_id = ps.id
                    ) c ON TRUE
                    WHERE ps.id = :setId
                      AND (ps.selection_mode = 'DYNAMIC' OR COALESCE(c.all_visible, false))
                    """,
            nativeQuery = true)
    Optional<CatalogDetailRow> findVisibleById(@Param("setId") UUID setId);

    @Query(
            value =
                    """
                    SELECT q.part_number AS partNumber,
                           count(*) AS questionCount,
                           count(DISTINCT q.group_id) AS groupCount
                    FROM set_items si
                    JOIN questions q ON q.id = si.question_id OR (q.group_id = si.group_id AND q.in_current_group)
                    WHERE si.set_id = :setId AND q.part_number IS NOT NULL
                    GROUP BY q.part_number
                    ORDER BY q.part_number
                    """,
            nativeQuery = true)
    List<PartBreakdownRow> findPartBreakdown(@Param("setId") UUID setId);

    // Keep all_visible rule in sync with findCatalogRows; locks practice tables FOR SHARE without
    // joining content-owned tables.
    @Query(
            value =
                    """
                    SELECT ps.id AS setId,
                           ps.published_revision_id AS setRevisionId,
                           ps.category AS category,
                           ps.part_number AS setPartNumber,
                           ps.selection_mode AS selectionMode,
                           ps.selection_config::text AS selectionConfig,
                           ps.time_limit_seconds AS timeLimitSeconds,
                           ps.topic_id AS topicId,
                           ps.deck_id AS deckId,
                           COALESCE(s.slot_count, 0) AS slotCount,
                           (COALESCE(s.slot_count, 0) > 0
                            AND COALESCE(sq.matched_slots, 0) + COALESCE(gq.matched_slots, 0) = COALESCE(s.slot_count, 0)
                            AND COALESCE(sq.all_visible, true)
                            AND COALESCE(gq.all_visible, true)) AS allVisible,
                           md5(COALESCE(sq.sig, '') || '#' || COALESCE(gq.sig, '')) AS childSignature,
                           s.slot_specs AS slotSpecs
                    FROM practice_sets ps
                    JOIN catalog_visible_items ci
                        ON ci.id = ps.id AND ci.published_revision_id = ps.published_revision_id
                    LEFT JOIN LATERAL (
                        SELECT count(*) AS slot_count,
                               string_agg(
                                   COALESCE(si.group_id::text, '') || ':' || COALESCE(si.question_id::text, ''),
                                   ',' ORDER BY si.position
                               ) AS slot_specs
                        FROM set_items si
                        WHERE si.set_id = ps.id
                    ) s ON TRUE
                    LEFT JOIN LATERAL (
                        SELECT count(DISTINCT x.si_id) AS matched_slots,
                               bool_and(x.row_visible) AS all_visible,
                               string_agg(x.sig_part, ';' ORDER BY x.si_position, x.q_id) AS sig
                        FROM (
                            SELECT si.id AS si_id,
                                   si.position AS si_position,
                                   q.id AS q_id,
                                   (vq.id IS NOT NULL AND q.category = ps.category) AS row_visible,
                                   si.position::text || '|' || q.id::text || '|' || COALESCE(q.published_revision_id::text, '') AS sig_part
                            FROM set_items si
                            JOIN questions q ON q.id = si.question_id
                            LEFT JOIN catalog_visible_items vq
                                ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                            WHERE si.set_id = ps.id AND si.question_id IS NOT NULL
                            FOR SHARE OF q
                        ) x
                    ) sq ON TRUE
                    LEFT JOIN LATERAL (
                        SELECT count(DISTINCT x.si_id) AS matched_slots,
                               bool_and(x.row_visible) AS all_visible,
                               string_agg(x.sig_part, ';' ORDER BY x.si_position, x.q_id) AS sig
                        FROM (
                            SELECT si.id AS si_id,
                                   si.position AS si_position,
                                   q.id AS q_id,
                                   (vg.id IS NOT NULL AND g.category = 'TOEIC' AND vq.id IS NOT NULL AND q.category = ps.category) AS row_visible,
                                   si.position::text || '|' || g.id::text || '|' || COALESCE(g.published_revision_id::text, '')
                                       || '|' || q.id::text || '|' || COALESCE(q.published_revision_id::text, '')
                                       || '|' || COALESCE(q.group_position::text, '') AS sig_part
                            FROM set_items si
                            JOIN question_groups g ON g.id = si.group_id
                            LEFT JOIN catalog_visible_items vg
                                ON vg.id = g.id AND vg.published_revision_id = g.published_revision_id
                            JOIN questions q ON q.group_id = g.id AND q.in_current_group
                            LEFT JOIN catalog_visible_items vq
                                ON vq.id = q.id AND vq.published_revision_id = q.published_revision_id
                            WHERE si.set_id = ps.id AND si.group_id IS NOT NULL
                            FOR SHARE OF g, q
                        ) x
                    ) gq ON TRUE
                    WHERE ps.id = :setId
                    FOR SHARE OF ps
                    """,
            nativeQuery = true)
    Optional<FixedSealVersionRow> findFixedSealVersion(@Param("setId") UUID setId);
}
