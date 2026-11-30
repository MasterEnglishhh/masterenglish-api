package com.masterenglish.api.modules.results.repository;

import com.masterenglish.api.modules.results.entity.Attempt;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ResultsReportRepository extends JpaRepository<Attempt, UUID> {
    interface CountRow {
        long getAttemptCount();

        long getQuestionCount();

        long getCorrectCount();

        long getWrongCount();

        long getUnansweredCount();
    }

    interface AggregateRow extends CountRow {
        String getKind();

        Integer getPartNumber();
    }

    interface TopicRow extends CountRow {
        UUID getTopicId();
    }

    interface DailyRow extends CountRow {
        String getDay();
    }

    String FACTS =
            """
        WITH raw AS (
          SELECT a.id AS attempt_id,a.category,s.part_number,s.topic_id,
                 COALESCE(a.effective_finished_at,a.submitted_at) AS finished_at,
                 ARRAY(SELECT DISTINCT value::uuid FROM jsonb_array_elements_text(
                   COALESCE(s.question_snapshot#>'{meta,topic_ids}','[]'::jsonb)) ORDER BY value::uuid) AS topics,
                 (ans.is_correct IS TRUE) AS correct,(ans.selected_option_id IS NULL) AS unanswered
          FROM attempts a JOIN attempt_question_snapshots s ON s.attempt_id=a.id
          LEFT JOIN attempt_answers ans ON ans.attempt_id=s.attempt_id AND ans.question_position=s.position
          WHERE a.user_id=:userId AND a.status='SUBMITTED'
            AND (:category='' OR a.category=:category) AND (:sourceType='' OR a.source_type=:sourceType)
            AND (CAST(:from AS timestamptz) IS NULL OR COALESCE(a.effective_finished_at,a.submitted_at)>=CAST(:from AS timestamptz))
            AND (CAST(:until AS timestamptz) IS NULL OR COALESCE(a.effective_finished_at,a.submitted_at)<CAST(:until AS timestamptz))
            AND (:partNumber=0 OR s.part_number=:partNumber)
        ), facts AS (
          SELECT *,CASE WHEN category='GRAMMAR' THEN COALESCE(topic_id,topics[1]) ELSE topics[1] END AS attributed FROM raw
        )
        """;
    String COUNTS =
            """
        count(DISTINCT attempt_id) AS attemptCount,count(*) AS questionCount,
        count(*) FILTER (WHERE correct) AS correctCount,
        count(*) FILTER (WHERE NOT correct AND NOT unanswered) AS wrongCount,
        count(*) FILTER (WHERE unanswered) AS unansweredCount
        """;
    String ALLOCATION = "(:hasTopic=false OR attributed=:topicId)";

    @Query(
            value =
                    FACTS
                            + " SELECT 'TOTAL' AS kind,NULL::int AS partNumber,"
                            + COUNTS
                            + " FROM facts WHERE "
                            + ALLOCATION
                            + " UNION ALL SELECT 'LISTENING',NULL::int,"
                            + COUNTS
                            + " FROM facts WHERE category='TOEIC' AND part_number BETWEEN 1 AND 4 AND "
                            + ALLOCATION
                            + " UNION ALL SELECT 'READING',NULL::int,"
                            + COUNTS
                            + " FROM facts WHERE category='TOEIC' AND part_number BETWEEN 5 AND 7 AND "
                            + ALLOCATION
                            + " UNION ALL SELECT 'PART',part_number::int,"
                            + COUNTS
                            + " FROM facts WHERE category='TOEIC' AND "
                            + ALLOCATION
                            + " GROUP BY part_number",
            nativeQuery = true)
    List<AggregateRow> aggregate(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("sourceType") String sourceType,
            @Param("from") Instant from,
            @Param("until") Instant until,
            @Param("partNumber") int partNumber,
            @Param("hasTopic") boolean hasTopic,
            @Param("topicId") UUID topicId);

    @Query(
            value =
                    FACTS
                            + " SELECT label.topic AS topicId,"
                            + COUNTS
                            + " FROM facts LEFT JOIN LATERAL unnest(CASE WHEN :multiLabel THEN topics ELSE ARRAY[attributed] END) AS label(topic) ON true"
                            + " WHERE (:hasTopic=false OR label.topic=:topicId) GROUP BY label.topic ORDER BY label.topic NULLS LAST",
            nativeQuery = true)
    List<TopicRow> topics(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("sourceType") String sourceType,
            @Param("from") Instant from,
            @Param("until") Instant until,
            @Param("partNumber") int partNumber,
            @Param("hasTopic") boolean hasTopic,
            @Param("topicId") UUID topicId,
            @Param("multiLabel") boolean multiLabel);

    @Query(
            value =
                    FACTS
                            + " SELECT ((finished_at AT TIME ZONE :timezone)::date)::text AS day,"
                            + COUNTS
                            + " FROM facts WHERE "
                            + ALLOCATION
                            + " GROUP BY 1 ORDER BY 1",
            nativeQuery = true)
    List<DailyRow> daily(
            @Param("userId") UUID userId,
            @Param("category") String category,
            @Param("sourceType") String sourceType,
            @Param("from") Instant from,
            @Param("until") Instant until,
            @Param("partNumber") int partNumber,
            @Param("hasTopic") boolean hasTopic,
            @Param("topicId") UUID topicId,
            @Param("timezone") String timezone);
}
