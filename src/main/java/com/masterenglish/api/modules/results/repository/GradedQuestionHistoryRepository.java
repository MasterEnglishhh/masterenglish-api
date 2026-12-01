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
public interface GradedQuestionHistoryRepository extends JpaRepository<Attempt, UUID> {
    interface HistoryRow {
        UUID getQuestionId();

        UUID getAttemptId();

        UUID getSnapshotId();

        Instant getFinishedAt();

        String getCategory();

        Integer getPartNumber();

        UUID[] getTopicIds();

        int getDisplayNumber();

        String getPrompt();

        boolean getCorrect();

        boolean getUnanswered();
    }

    @Query(
            value =
                    """
            SELECT s.question_id AS questionId,a.id AS attemptId,s.id AS snapshotId,
                   COALESCE(a.effective_finished_at,a.submitted_at) AS finishedAt,
                   s.category,s.part_number AS partNumber,
                   ARRAY(SELECT DISTINCT value::uuid FROM jsonb_array_elements_text(
                     COALESCE(s.question_snapshot#>'{meta,topic_ids}','[]'::jsonb)) ORDER BY value::uuid) AS topicIds,
                   COALESCE(s.display_number,s.position) AS displayNumber,
                   left(s.question_snapshot->>'prompt',500) AS prompt,
                   (ans.is_correct IS TRUE) AS correct,(ans.selected_option_id IS NULL) AS unanswered
            FROM attempts a JOIN attempt_question_snapshots s ON s.attempt_id=a.id
            LEFT JOIN attempt_answers ans ON ans.attempt_id=s.attempt_id AND ans.question_position=s.position
            WHERE a.user_id=:userId AND a.status='SUBMITTED' AND s.question_id IN (:questionIds)
            ORDER BY s.question_id,finishedAt,a.id
            """,
            nativeQuery = true)
    List<HistoryRow> findHistory(
            @Param("userId") UUID userId, @Param("questionIds") List<UUID> questionIds);
}
