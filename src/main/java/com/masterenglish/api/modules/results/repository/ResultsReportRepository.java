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

    interface DashboardRow extends CountRow {
        String getScope();

        long getInProgressCount();
    }

    @Query(
            value =
                    """
        WITH owned AS (
          SELECT id, category, status, total_count, correct_count, answered_count,
                 COALESCE(effective_finished_at,submitted_at) AS finished_at
          FROM attempts WHERE user_id=:userId AND status IN ('SUBMITTED','IN_PROGRESS')
        ), toeic_facts AS (
          SELECT a.id AS attempt_id, a.finished_at, s.part_number,
                 (ans.selected_option_id IS NOT NULL AND ans.is_correct IS TRUE) AS correct,
                 (ans.selected_option_id IS NULL) AS unanswered
          FROM owned a JOIN attempt_question_snapshots s ON s.attempt_id=a.id
          LEFT JOIN attempt_answers ans ON ans.attempt_id=s.attempt_id AND ans.question_position=s.position
          WHERE a.status='SUBMITTED' AND a.category='TOEIC' AND s.part_number BETWEEN 1 AND 7
        ), attempts_by_category AS (
          SELECT category, count(*) FILTER (WHERE status='SUBMITTED') AS submitted,
                 count(*) FILTER (WHERE status='IN_PROGRESS') AS in_progress
          FROM owned GROUP BY category
        ), summaries AS (
          SELECT category AS scope,
                 count(*) AS attemptCount,
                 COALESCE(sum(total_count), 0) AS questionCount,
                 COALESCE(sum(COALESCE(correct_count, 0)), 0) AS correctCount,
                 COALESCE(sum(GREATEST(0, COALESCE(answered_count, 0) - COALESCE(correct_count, 0))), 0) AS wrongCount,
                 COALESCE(sum(GREATEST(0, total_count - COALESCE(answered_count, 0))), 0) AS unansweredCount
          FROM owned WHERE status='SUBMITTED' GROUP BY category
          UNION ALL
          SELECT CASE WHEN part_number BETWEEN 1 AND 4 THEN 'LISTENING' ELSE 'READING' END, """
                            + COUNTS
                            + """
          FROM toeic_facts GROUP BY 1
          UNION ALL
          SELECT 'PART_' || part_number, """
                            + COUNTS
                            + """
          FROM toeic_facts WHERE finished_at>=:since GROUP BY 1
          UNION ALL
          SELECT CASE WHEN finished_at>=:since THEN 'CURRENT_PERIOD' ELSE 'PREVIOUS_PERIOD' END,
                 count(*) AS attemptCount,
                 COALESCE(sum(total_count), 0) AS questionCount,
                 COALESCE(sum(COALESCE(correct_count, 0)), 0) AS correctCount,
                 COALESCE(sum(GREATEST(0, COALESCE(answered_count, 0) - COALESCE(correct_count, 0))), 0) AS wrongCount,
                 COALESCE(sum(GREATEST(0, total_count - COALESCE(answered_count, 0))), 0) AS unansweredCount
          FROM owned WHERE status='SUBMITTED' AND finished_at>=:previousSince GROUP BY 1
        )
        SELECT COALESCE(s.scope,a.category) AS scope, COALESCE(a.submitted,s.attemptCount,0) AS attemptCount,
               COALESCE(a.in_progress,0) AS inProgressCount, COALESCE(s.questionCount,0) AS questionCount,
               COALESCE(s.correctCount,0) AS correctCount, COALESCE(s.wrongCount,0) AS wrongCount,
               COALESCE(s.unansweredCount,0) AS unansweredCount
        FROM summaries s FULL JOIN attempts_by_category a ON a.category=s.scope
        """,
            nativeQuery = true)
    List<DashboardRow> dashboardCounts(UUID userId, Instant since, Instant previousSince);

    interface DashboardAttemptRow {
        UUID getId();

        String getCategory();

        String getSourceType();

        int getTotalCount();

        Integer getCorrectCount();

        Integer getScore();

        Instant getSubmittedAt();

        Instant getEffectiveFinishedAt();

        String getParts();
    }

    @Query(
            value =
                    """
        SELECT a.id,a.category,a.source_type AS sourceType,a.total_count AS totalCount,
               a.correct_count AS correctCount,a.score,a.submitted_at AS submittedAt,
               COALESCE(a.effective_finished_at,a.submitted_at) AS effectiveFinishedAt,
               (SELECT string_agg(DISTINCT s.part_number::text, ',' ORDER BY s.part_number::text)
                FROM attempt_question_snapshots s WHERE s.attempt_id=a.id) AS parts
        FROM (VALUES ('VOCABULARY'), ('GRAMMAR'), ('TOEIC')) AS categories(category)
        CROSS JOIN LATERAL (
            SELECT * FROM attempts a WHERE a.user_id=:userId AND a.status='SUBMITTED'
            AND a.category=categories.category
            ORDER BY COALESCE(a.effective_finished_at,a.submitted_at) DESC,a.id DESC LIMIT 5
        ) a ORDER BY effectiveFinishedAt DESC,a.id DESC
        """,
            nativeQuery = true)
    List<DashboardAttemptRow> dashboardRecentAttempts(UUID userId);
}
