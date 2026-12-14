package com.masterenglish.api.modules.results.repository;

import com.masterenglish.api.modules.results.entity.Attempt;
import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AttemptRepository
        extends JpaRepository<Attempt, UUID>, AttemptSnapshotWriteOperations {

    interface ReplayRow {
        UUID getId();

        String getRequestHash();

        String getStatus();
    }

    interface OpenAttemptRow {
        UUID getId();

        UUID getUserId();

        String getCategory();

        String getSourceType();

        int getScoringVersion();

        int getTotalCount();

        Instant getStartedAt();

        Instant getDeadlineAt();

        Instant getLastActiveAt();
    }

    interface AttemptHeaderRow {
        UUID getId();

        String getCategory();

        String getSourceType();

        UUID getSourceSetId();

        UUID getSourceTopicId();

        String getStatus();

        String getAttemptMode();

        int getTotalCount();

        Instant getStartedAt();

        Instant getLastActiveAt();

        Instant getDeadlineAt();

        UUID[] getTopicIds();

        String getSourceConfigJson();
    }

    interface PublicGroupRow {
        UUID getId();

        int getOrdinal();

        int getPartNumber();

        String getPublicJson();
    }

    interface PublicQuestionRow {
        UUID getId();

        int getPosition();

        int getDisplayNumber();

        UUID getGroupSnapshotId();

        Integer getPartNumber();

        String getQuestionJson();
    }

    interface PublicOptionRow {
        UUID getSnapshotId();

        UUID getId();

        int getPosition();

        String getLabel();

        String getBody();
    }

    interface SavedAnswerRow {
        UUID getSnapshotId();

        UUID getSelectedOptionId();

        int getVersion();
    }

    interface TopicStatsRow {
        UUID getTopicId();

        long getAttemptCount();

        long getQuestionCount();

        long getCorrectCount();
    }

    interface GradedRow {
        UUID getQuestionId();

        Integer getPartNumber();

        boolean getCorrect();

        boolean getUnanswered();
    }

    interface LockAttemptRow {
        UUID getId();

        UUID getUserId();

        String getCategory();

        String getSourceType();

        int getScoringVersion();

        int getTotalCount();

        Instant getStartedAt();

        Instant getDeadlineAt();

        Instant getLastActiveAt();

        String getStatus();
    }

    interface AnswerSlotRow {
        UUID getSelectedOptionId();

        int getVersion();

        UUID getLastRequestId();

        Instant getAnsweredAt();

        boolean getOptionOk();
    }

    interface PartBreakdownRow {
        int getPartNumber();

        long getTotalCount();

        long getCorrectCount();

        long getAnsweredCount();
    }

    interface ResultHeaderRow {
        UUID getId();

        String getCategory();

        String getSourceType();

        UUID getSourceSetId();

        UUID getSourceTopicId();

        String getStatus();

        String getAttemptMode();

        int getTotalCount();

        Integer getCorrectCount();

        Integer getAnsweredCount();

        Integer getListeningCorrect();

        Integer getReadingCorrect();

        Instant getStartedAt();

        Instant getDeadlineAt();

        Instant getSubmittedAt();

        Instant getEffectiveFinishedAt();

        String getSubmitReason();

        Integer getDurationSeconds();

        UUID[] getTopicIds();

        String getSourceConfigJson();
    }

    interface ResultGroupRow {
        UUID getId();

        int getOrdinal();

        int getPartNumber();

        String getPublicJson();

        String getPrivateJson();
    }

    interface ResultQuestionRow {
        UUID getId();

        int getPosition();

        int getDisplayNumber();

        UUID getGroupSnapshotId();

        Integer getPartNumber();

        String getQuestionJson();

        String getAnswerKeyJson();

        UUID getSourceRevisionId();
    }

    interface ResultOptionRow {
        UUID getSnapshotId();

        UUID getId();

        int getPosition();

        String getLabel();

        String getBody();
    }

    interface ResultAnswerRow {
        UUID getSnapshotId();

        UUID getSelectedOptionId();

        Boolean getIsCorrect();
    }

    interface TutorQuestionRow {
        String getCategory();

        String getStatus();

        UUID getAttemptSourceRevisionId();

        Integer getPartNumber();

        String getQuestionJson();

        String getAnswerKeyJson();

        UUID getSourceRevisionId();

        String getGroupPublicJson();

        String getGroupPrivateJson();

        UUID getGroupSourceRevisionId();

        UUID getSelectedOptionId();

        Boolean getIsCorrect();
    }

    interface TutorOptionRow {
        UUID getId();

        String getLabel();

        String getBody();
    }

    @Query(
            value =
                    """
                    SELECT id, request_hash AS requestHash, status
                    FROM attempts
                    WHERE user_id = :userId AND request_id = :requestId
                    """,
            nativeQuery = true)
    Optional<ReplayRow> findReplayRow(
            @Param("userId") UUID userId, @Param("requestId") UUID requestId);

    @Query(
            value =
                    """
                    SELECT a.category, a.status, a.source_revision_id AS attemptSourceRevisionId,
                           s.part_number AS partNumber,
                           s.question_snapshot::text AS questionJson,
                           s.answer_key_snapshot::text AS answerKeyJson,
                           s.source_revision_id AS sourceRevisionId,
                           g.public_snapshot::text AS groupPublicJson,
                           g.private_snapshot::text AS groupPrivateJson,
                           g.source_revision_id AS groupSourceRevisionId,
                           ans.selected_option_id AS selectedOptionId,
                           ans.is_correct AS isCorrect
                    FROM attempts a
                    JOIN attempt_question_snapshots s ON s.attempt_id = a.id
                    LEFT JOIN attempt_group_snapshots g ON g.id = s.group_snapshot_id
                    LEFT JOIN attempt_answers ans
                      ON ans.attempt_id = s.attempt_id AND ans.snapshot_id = s.id
                    WHERE a.id = :attemptId AND a.user_id = :userId AND s.id = :snapshotId
                    """,
            nativeQuery = true)
    Optional<TutorQuestionRow> findTutorQuestion(
            @Param("userId") UUID userId,
            @Param("attemptId") UUID attemptId,
            @Param("snapshotId") UUID snapshotId);

    @Query(
            value =
                    """
                    SELECT id, label, body
                    FROM attempt_snapshot_options
                    WHERE attempt_id = :attemptId AND snapshot_id = :snapshotId
                    ORDER BY position
                    """,
            nativeQuery = true)
    List<TutorOptionRow> findTutorOptions(
            @Param("attemptId") UUID attemptId, @Param("snapshotId") UUID snapshotId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE attempts
                    SET status = 'ABANDONED', abandoned_at = :now, updated_at = :now
                    WHERE user_id = :userId
                      AND status = 'IN_PROGRESS'
                      AND deadline_at IS NULL
                      AND last_active_at <= :cutoff
                    """,
            nativeQuery = true)
    int abandonIdleAttempts(
            @Param("userId") UUID userId,
            @Param("cutoff") Instant cutoff,
            @Param("now") Instant now);

    /** B18 for the one attempt a write has locked: idle, untimed and open becomes ABANDONED. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE attempts
                    SET status = 'ABANDONED', abandoned_at = :now, updated_at = :now
                    WHERE id = :attemptId AND status = 'IN_PROGRESS'
                    """,
            nativeQuery = true)
    int abandonAttempt(@Param("attemptId") UUID attemptId, @Param("now") Instant now);

    @Query(
            value =
                    """
                    SELECT id, user_id AS userId, category, source_type AS sourceType,
                           scoring_version AS scoringVersion, total_count AS totalCount,
                           started_at AS startedAt, deadline_at AS deadlineAt,
                           last_active_at AS lastActiveAt
                    FROM attempts
                    WHERE user_id = :userId AND status = 'IN_PROGRESS'
                    ORDER BY id
                    FOR UPDATE
                    """,
            nativeQuery = true)
    List<OpenAttemptRow> lockOpenAttempts(@Param("userId") UUID userId);

    // R1
    @Query(
            value =
                    """
                    SELECT a.id, a.category, a.source_type AS sourceType,
                           a.source_config::text AS sourceConfigJson, a.source_set_id AS sourceSetId, a.source_topic_id AS sourceTopicId,
                           a.status, a.attempt_mode AS attemptMode, a.total_count AS totalCount,
                           a.started_at AS startedAt, a.last_active_at AS lastActiveAt,
                           a.deadline_at AS deadlineAt,
                           ARRAY(SELECT ast.topic_id FROM attempt_source_topics ast
                                 WHERE ast.attempt_id = a.id ORDER BY ast.topic_id) AS topicIds
                    FROM attempts a
                    WHERE a.id = :attemptId AND a.user_id = :userId
                    """,
            nativeQuery = true)
    Optional<AttemptHeaderRow> findHeader(
            @Param("attemptId") UUID attemptId, @Param("userId") UUID userId);

    // R2
    @Query(
            value =
                    """
                    SELECT id, ordinal, part_number AS partNumber,
                           public_snapshot::text AS publicJson
                    FROM attempt_group_snapshots
                    WHERE attempt_id = :attemptId
                    ORDER BY ordinal
                    """,
            nativeQuery = true)
    List<PublicGroupRow> findPublicGroups(@Param("attemptId") UUID attemptId);

    // R3
    @Query(
            value =
                    """
                    SELECT id, position, display_number AS displayNumber,
                           group_snapshot_id AS groupSnapshotId, part_number AS partNumber,
                           question_snapshot::text AS questionJson
                    FROM attempt_question_snapshots
                    WHERE attempt_id = :attemptId
                    ORDER BY position
                    """,
            nativeQuery = true)
    List<PublicQuestionRow> findPublicQuestions(@Param("attemptId") UUID attemptId);

    // R4
    @Query(
            value =
                    """
                    SELECT snapshot_id AS snapshotId, id, position, label, body
                    FROM attempt_snapshot_options
                    WHERE attempt_id = :attemptId
                    ORDER BY question_position, position
                    """,
            nativeQuery = true)
    List<PublicOptionRow> findPublicOptions(@Param("attemptId") UUID attemptId);

    // R5
    @Query(
            value =
                    """
                    SELECT snapshot_id AS snapshotId, selected_option_id AS selectedOptionId, version
                    FROM attempt_answers
                    WHERE attempt_id = :attemptId
                    """,
            nativeQuery = true)
    List<SavedAnswerRow> findSavedAnswers(@Param("attemptId") UUID attemptId);

    @Query(
            value =
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM attempts a
                        JOIN attempt_media_refs r ON r.attempt_id = a.id
                        WHERE a.id = :attemptId
                          AND a.user_id = :userId
                          AND r.media_asset_id = :mediaAssetId
                          AND (
                              a.status = 'SUBMITTED'
                              OR EXISTS (
                                  SELECT 1
                                  FROM attempt_group_snapshots g
                                  WHERE g.attempt_id = a.id
                                    AND g.public_snapshot -> 'materials'
                                        @> jsonb_build_array(
                                            jsonb_build_object(
                                                'media_asset_id', CAST(:mediaAssetId AS text)))
                              )
                              OR EXISTS (
                                  SELECT 1
                                  FROM attempt_question_snapshots q
                                  WHERE q.attempt_id = a.id
                                    AND q.question_snapshot -> 'materials'
                                        @> jsonb_build_array(
                                            jsonb_build_object(
                                                'media_asset_id', CAST(:mediaAssetId AS text)))
                              )
                          )
                    )
                    """,
            nativeQuery = true)
    boolean hasAccessibleMediaRef(
            @Param("attemptId") UUID attemptId,
            @Param("userId") UUID userId,
            @Param("mediaAssetId") UUID mediaAssetId);

    @Query(
            value =
                    """
                    SELECT s.topic_id AS topicId,
                           count(DISTINCT a.id) AS attemptCount,
                           count(*) AS questionCount,
                           count(*) FILTER (WHERE ans.is_correct) AS correctCount
                    FROM attempts a
                    JOIN attempt_question_snapshots s ON s.attempt_id = a.id
                    JOIN attempt_answers ans
                        ON ans.attempt_id = s.attempt_id AND ans.question_position = s.position
                    WHERE a.user_id = :userId
                      AND a.status = 'SUBMITTED'
                      AND a.category = 'GRAMMAR'
                    GROUP BY s.topic_id
                    ORDER BY s.topic_id
                    """,
            nativeQuery = true)
    List<TopicStatsRow> topicStatistics(@Param("userId") UUID userId);

    // G1
    @Query(
            value =
                    """
                    UPDATE attempt_answers aa
                    SET is_correct = (aa.selected_option_id IS NOT NULL
                                      AND aa.selected_option_id = (s.answer_key_snapshot->>'correct_option_snapshot_id')::uuid),
                        updated_at = :now
                    FROM attempt_question_snapshots s
                    WHERE s.attempt_id = aa.attempt_id
                      AND s.position = aa.question_position
                      AND aa.attempt_id = :attemptId
                    RETURNING s.question_id AS questionId,
                              s.part_number AS partNumber,
                              aa.is_correct AS correct,
                              (aa.selected_option_id IS NULL) AS unanswered
                    """,
            nativeQuery = true)
    List<GradedRow> gradeAndReturn(@Param("attemptId") UUID attemptId, @Param("now") Instant now);

    // G2
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE attempts
                    SET status = 'SUBMITTED',
                        submitted_at = :now,
                        effective_finished_at = :effectiveFinishedAt,
                        submit_reason = :submitReason,
                        correct_count = :correctCount,
                        answered_count = :answeredCount,
                        score = CASE WHEN scoring_version = 1 THEN :legacyPercent ELSE :correctCount END,
                        listening_correct = :listeningCorrect,
                        reading_correct = :readingCorrect,
                        duration_seconds = :durationSeconds,
                        last_active_at = :now,
                        updated_at = :now,
                        version = version + 1
                    WHERE id = :attemptId AND status = 'IN_PROGRESS'
                    """,
            nativeQuery = true)
    int finalizeAttempt(
            @Param("attemptId") UUID attemptId,
            @Param("now") Instant now,
            @Param("effectiveFinishedAt") Instant effectiveFinishedAt,
            @Param("submitReason") String submitReason,
            @Param("correctCount") int correctCount,
            @Param("answeredCount") int answeredCount,
            @Param("legacyPercent") int legacyPercent,
            @Param("listeningCorrect") Integer listeningCorrect,
            @Param("readingCorrect") Integer readingCorrect,
            @Param("durationSeconds") int durationSeconds);

    // A1 / S1
    @Query(
            value =
                    """
                    SELECT id, user_id AS userId, category, source_type AS sourceType,
                           scoring_version AS scoringVersion, total_count AS totalCount,
                           started_at AS startedAt, deadline_at AS deadlineAt,
                           last_active_at AS lastActiveAt, status
                    FROM attempts
                    WHERE id = :attemptId AND user_id = :userId
                    FOR UPDATE
                    """,
            nativeQuery = true)
    Optional<LockAttemptRow> lockAttemptForUpdate(
            @Param("attemptId") UUID attemptId, @Param("userId") UUID userId);

    // A2
    @Query(
            value =
                    """
                    SELECT aa.selected_option_id AS selectedOptionId,
                           aa.version,
                           aa.last_request_id AS lastRequestId,
                           aa.answered_at AS answeredAt,
                           (CAST(:selectedOptionId AS uuid) IS NULL
                            OR EXISTS (SELECT 1 FROM attempt_snapshot_options o
                                       WHERE o.snapshot_id = aa.snapshot_id
                                         AND o.id = CAST(:selectedOptionId AS uuid))) AS optionOk
                    FROM attempt_answers aa
                    WHERE aa.attempt_id = :attemptId AND aa.snapshot_id = :snapshotId
                    FOR UPDATE OF aa
                    """,
            nativeQuery = true)
    Optional<AnswerSlotRow> lockAnswerSlot(
            @Param("attemptId") UUID attemptId,
            @Param("snapshotId") UUID snapshotId,
            @Param("selectedOptionId") String selectedOptionId);

    // A4
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE attempt_answers
                    SET selected_option_id = CAST(:selectedOptionId AS uuid),
                        answered_at = CASE WHEN CAST(:selectedOptionId AS uuid) IS NULL
                                           THEN CAST(NULL AS timestamptz)
                                           ELSE CAST(:now AS timestamptz) END,
                        version = version + 1,
                        last_request_id = :requestId,
                        updated_at = :now
                    WHERE attempt_id = :attemptId
                      AND snapshot_id = :snapshotId
                      AND version = :expectedVersion
                    """,
            nativeQuery = true)
    int updateAnswerCas(
            @Param("attemptId") UUID attemptId,
            @Param("snapshotId") UUID snapshotId,
            @Param("selectedOptionId") String selectedOptionId,
            @Param("requestId") UUID requestId,
            @Param("expectedVersion") int expectedVersion,
            @Param("now") Instant now);

    // A5
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE attempts
                    SET last_active_at = :now
                    WHERE id = :attemptId
                    """,
            nativeQuery = true)
    int touchLastActiveAt(@Param("attemptId") UUID attemptId, @Param("now") Instant now);

    // S1'
    @Query(
            value =
                    """
                    SELECT s.part_number AS partNumber,
                           count(*) AS totalCount,
                           count(*) FILTER (WHERE aa.is_correct) AS correctCount,
                           count(aa.selected_option_id) AS answeredCount
                    FROM attempt_answers aa
                    JOIN attempt_question_snapshots s
                      ON s.attempt_id = aa.attempt_id AND s.position = aa.question_position
                    WHERE aa.attempt_id = :attemptId AND s.part_number IS NOT NULL
                    GROUP BY s.part_number
                    ORDER BY s.part_number
                    """,
            nativeQuery = true)
    List<PartBreakdownRow> findPartBreakdownForResult(@Param("attemptId") UUID attemptId);

    // Q1
    @Query(
            value =
                    """
                    SELECT a.id, a.category, a.source_type AS sourceType,
                           a.source_config::text AS sourceConfigJson, a.source_set_id AS sourceSetId, a.source_topic_id AS sourceTopicId,
                           a.status, a.attempt_mode AS attemptMode, a.total_count AS totalCount,
                           a.correct_count AS correctCount, a.answered_count AS answeredCount,
                           a.listening_correct AS listeningCorrect, a.reading_correct AS readingCorrect,
                           a.started_at AS startedAt, a.deadline_at AS deadlineAt,
                           a.submitted_at AS submittedAt, a.effective_finished_at AS effectiveFinishedAt,
                           a.submit_reason AS submitReason, a.duration_seconds AS durationSeconds,
                           ARRAY(SELECT ast.topic_id FROM attempt_source_topics ast
                                 WHERE ast.attempt_id = a.id ORDER BY ast.topic_id) AS topicIds
                    FROM attempts a
                    WHERE a.id = :attemptId AND a.user_id = :userId
                    """,
            nativeQuery = true)
    Optional<ResultHeaderRow> findHeaderForResult(
            @Param("attemptId") UUID attemptId, @Param("userId") UUID userId);

    // Q2
    @Query(
            value =
                    """
                    SELECT id, ordinal, part_number AS partNumber,
                           public_snapshot::text AS publicJson,
                           private_snapshot::text AS privateJson
                    FROM attempt_group_snapshots
                    WHERE attempt_id = :attemptId
                    ORDER BY ordinal
                    """,
            nativeQuery = true)
    List<ResultGroupRow> findGroupsForResult(@Param("attemptId") UUID attemptId);

    // Q3
    @Query(
            value =
                    """
                    SELECT id, position, display_number AS displayNumber,
                           group_snapshot_id AS groupSnapshotId, part_number AS partNumber,
                           question_snapshot::text AS questionJson,
                           answer_key_snapshot::text AS answerKeyJson
                    FROM attempt_question_snapshots
                    WHERE attempt_id = :attemptId
                    ORDER BY position
                    """,
            nativeQuery = true)
    List<ResultQuestionRow> findQuestionsForResult(@Param("attemptId") UUID attemptId);

    // Q4
    @Query(
            value =
                    """
                    SELECT snapshot_id AS snapshotId, id, position, label, body
                    FROM attempt_snapshot_options
                    WHERE attempt_id = :attemptId
                    ORDER BY question_position, position
                    """,
            nativeQuery = true)
    List<ResultOptionRow> findOptionsForResult(@Param("attemptId") UUID attemptId);

    // Q5
    @Query(
            value =
                    """
                    SELECT snapshot_id AS snapshotId, selected_option_id AS selectedOptionId,
                           is_correct AS isCorrect
                    FROM attempt_answers
                    WHERE attempt_id = :attemptId
                    """,
            nativeQuery = true)
    List<ResultAnswerRow> findAnswersForResult(@Param("attemptId") UUID attemptId);

    interface RecentSubmittedAttemptRow {
        UUID getId();

        String getSourceType();

        int getTotalCount();

        Integer getCorrectCount();

        Integer getScore();

        Instant getSubmittedAt();
    }

    interface AttemptHistoryRow {
        UUID getId();

        String getCategory();

        String getSourceType();

        UUID getSourceSetId();

        UUID getSourceTopicId();

        UUID[] getTopicIds();

        String getStatus();

        int getTotalCount();

        Integer getCorrectCount();

        int getScoringVersion();

        Integer getScore();

        Instant getStartedAt();

        Instant getSubmittedAt();

        Instant getHistoryAt();

        Instant getEffectiveFinishedAt();

        Integer getAnsweredCount();

        Integer getDurationSeconds();

        Integer[] getPartNumbers();

        String getAttemptMode();

        Integer getListeningCorrect();

        Integer getReadingCorrect();
    }

    boolean existsByIdAndUserId(UUID id, UUID userId);

    long countByUserIdAndCategoryAndStatus(UUID userId, String category, String status);

    @Query(
            value =
                    """
                    SELECT avg(
                        CASE
                            WHEN a.scoring_version = 1 THEN a.score::double precision
                            WHEN a.total_count > 0
                                THEN ROUND((a.correct_count * 100.0) / a.total_count)::double precision
                            ELSE NULL
                        END)
                    FROM attempts a
                    WHERE a.user_id = :userId
                      AND a.status = 'SUBMITTED'
                      AND a.category = 'GRAMMAR'
                    """,
            nativeQuery = true)
    Double averageGrammarScorePercentByUserId(@Param("userId") UUID userId);

    @Query(
            value =
                    """
                    SELECT a.id,
                           a.source_type AS sourceType,
                           a.total_count AS totalCount,
                           a.correct_count AS correctCount,
                           CASE
                               WHEN a.scoring_version = 1 THEN a.score
                               WHEN a.total_count > 0
                                   THEN ROUND((a.correct_count * 100.0) / a.total_count)::int
                               ELSE NULL
                           END AS score,
                           a.submitted_at AS submittedAt
                    FROM attempts a
                    WHERE a.user_id = :userId
                      AND a.status = 'SUBMITTED'
                      AND a.category = 'GRAMMAR'
                    ORDER BY a.submitted_at DESC, a.id DESC
                    LIMIT 5
                    """,
            nativeQuery = true)
    List<RecentSubmittedAttemptRow> findRecentSubmittedGrammar(@Param("userId") UUID userId);

    @Query(
            value =
                    """
                    SELECT s.topic_id AS topicId,
                           count(DISTINCT a.id) AS attemptCount,
                           count(*) AS questionCount,
                           count(*) FILTER (WHERE ans.is_correct) AS correctCount
                    FROM attempts a
                    JOIN attempt_question_snapshots s ON s.attempt_id = a.id
                    JOIN attempt_answers ans
                        ON ans.attempt_id = s.attempt_id AND ans.question_position = s.position
                    WHERE a.user_id = :userId
                      AND a.status = 'SUBMITTED'
                      AND a.category = 'GRAMMAR'
                      AND COALESCE(a.effective_finished_at,a.submitted_at) >= :since
                      AND s.topic_id IS NOT NULL
                    GROUP BY s.topic_id
                    ORDER BY s.topic_id
                    """,
            nativeQuery = true)
    List<TopicStatsRow> topicStatisticsSince(
            @Param("userId") UUID userId, @Param("since") Instant since);

    @Query(
            value =
                    """
                    SELECT DISTINCT to_char(
                        (COALESCE(effective_finished_at, submitted_at) AT TIME ZONE :timezone)::date,
                        'YYYY-MM-DD')
                    FROM attempts
                    WHERE user_id = :userId
                      AND status = 'SUBMITTED'
                      AND submitted_at IS NOT NULL
                    """,
            nativeQuery = true)
    List<String> findSubmittedLocalDays(
            @Param("userId") UUID userId, @Param("timezone") String timezone);

    String HISTORY_FROM =
            """
        FROM attempts a WHERE a.user_id=:userId
        AND (:hasStatus=false OR a.status=:status)
        AND (:hasSourceType=false OR a.source_type=:sourceType)
        AND (:hasCategory=false OR a.category=:category)
        AND (:hasRange=false OR (COALESCE(a.effective_finished_at,a.submitted_at,a.started_at)>=CAST(:from AS timestamptz)
          AND COALESCE(a.effective_finished_at,a.submitted_at,a.started_at)<CAST(:until AS timestamptz)))
        AND (:partNumber=0 OR EXISTS (SELECT 1 FROM attempt_question_snapshots sp WHERE sp.attempt_id=a.id AND sp.part_number=:partNumber))
        AND (:hasTopic=false OR EXISTS (SELECT 1 FROM attempt_question_snapshots st WHERE st.attempt_id=a.id
          AND (st.topic_id=:topicId OR st.question_snapshot#>'{meta,topic_ids}' @> jsonb_build_array(CAST(:topicId AS text)))))
        AND (:hasSourceSet=false OR a.source_set_id=:sourceSetId)
        """;

    @Query(
            value =
                    """
        SELECT a.id,a.category,a.source_type AS sourceType,a.source_set_id AS sourceSetId,
               a.source_topic_id AS sourceTopicId,
               ARRAY(SELECT ast.topic_id FROM attempt_source_topics ast WHERE ast.attempt_id=a.id ORDER BY ast.topic_id) AS topicIds,
               a.status,a.total_count AS totalCount,a.correct_count AS correctCount,a.scoring_version AS scoringVersion,a.score,
               a.started_at AS startedAt,a.submitted_at AS submittedAt,
               COALESCE(a.effective_finished_at,a.submitted_at,a.started_at) AS historyAt,
               a.effective_finished_at AS effectiveFinishedAt,a.answered_count AS answeredCount,a.duration_seconds AS durationSeconds,
               ARRAY(SELECT DISTINCT sp.part_number::int FROM attempt_question_snapshots sp WHERE sp.attempt_id=a.id AND sp.part_number IS NOT NULL ORDER BY sp.part_number::int) AS partNumbers,
               a.attempt_mode AS attemptMode,a.listening_correct AS listeningCorrect,a.reading_correct AS readingCorrect
        """
                            + HISTORY_FROM
                            + " ORDER BY COALESCE(a.effective_finished_at,a.submitted_at,a.started_at) DESC,a.id DESC",
            countQuery = "SELECT count(*) " + HISTORY_FROM,
            nativeQuery = true)
    Page<AttemptHistoryRow> findHistory(
            @Param("userId") UUID userId,
            @Param("hasStatus") boolean hasStatus,
            @Param("status") String status,
            @Param("hasSourceType") boolean hasSourceType,
            @Param("sourceType") String sourceType,
            @Param("hasCategory") boolean hasCategory,
            @Param("category") String category,
            @Param("hasRange") boolean hasRange,
            @Param("from") Instant from,
            @Param("until") Instant until,
            @Param("partNumber") int partNumber,
            @Param("hasTopic") boolean hasTopic,
            @Param("topicId") UUID topicId,
            @Param("hasSourceSet") boolean hasSourceSet,
            @Param("sourceSetId") UUID sourceSetId,
            Pageable pageable);

    interface AdminAttemptSummaryRow {
        long getTotalAttempts();

        long getSubmittedAttempts();

        long getInProgressAttempts();

        long getAbandonedAttempts();

        long getTotalCorrect();

        long getTotalQuestions();
    }

    interface AdminCategoryAttemptRow {
        String getCategory();

        long getSubmittedCount();

        long getTotalCorrect();

        long getTotalQuestions();
    }

    interface AdminDailyAttemptRow {
        String getDayKey();

        long getSubmittedCount();

        long getTotalCorrect();

        long getTotalQuestions();
    }

    @Query(
            value =
                    """
                    SELECT count(*) AS totalAttempts,
                           count(*) FILTER (WHERE status = 'SUBMITTED') AS submittedAttempts,
                           count(*) FILTER (WHERE status = 'IN_PROGRESS') AS inProgressAttempts,
                           count(*) FILTER (WHERE status = 'ABANDONED') AS abandonedAttempts,
                           COALESCE(sum(correct_count) FILTER (WHERE status = 'SUBMITTED'), 0) AS totalCorrect,
                           COALESCE(sum(total_count) FILTER (WHERE status = 'SUBMITTED'), 0) AS totalQuestions
                    FROM attempts
                    """,
            nativeQuery = true)
    AdminAttemptSummaryRow findAdminAttemptSummary();

    @Query(
            value =
                    """
                    SELECT category,
                           count(*) AS submittedCount,
                           COALESCE(sum(correct_count), 0) AS totalCorrect,
                           COALESCE(sum(total_count), 0) AS totalQuestions
                    FROM attempts
                    WHERE status = 'SUBMITTED'
                    GROUP BY category
                    ORDER BY submittedCount DESC
                    """,
            nativeQuery = true)
    List<AdminCategoryAttemptRow> findAdminAttemptsByCategory();

    @Query(
            value =
                    """
                    SELECT to_char(COALESCE(submitted_at, updated_at) AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD') AS dayKey,
                           count(*) AS submittedCount,
                           COALESCE(sum(correct_count), 0) AS totalCorrect,
                           COALESCE(sum(total_count), 0) AS totalQuestions
                    FROM attempts
                    WHERE status = 'SUBMITTED'
                      AND COALESCE(submitted_at, updated_at) >= :since
                    GROUP BY 1
                    ORDER BY 1
                    """,
            nativeQuery = true)
    List<AdminDailyAttemptRow> findAdminDailySubmittedAttempts(@Param("since") Instant since);
}
