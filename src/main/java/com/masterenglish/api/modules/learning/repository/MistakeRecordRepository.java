package com.masterenglish.api.modules.learning.repository;

import com.masterenglish.api.modules.learning.entity.MistakeRecord;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface MistakeRecordRepository extends JpaRepository<MistakeRecord, UUID> {

    /**
     * Applies one submitted attempt exactly once. The guard row turns redelivery into a no-op.
     * Returns the number of mistake rows inserted or updated (0 on redelivery).
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    WITH guard AS (
                        INSERT INTO mistake_processed_attempts (attempt_id, user_id, processed_at)
                        VALUES (:attemptId, :userId, :now)
                        ON CONFLICT (attempt_id) DO NOTHING
                        RETURNING attempt_id
                    ), wrong AS (
                        SELECT DISTINCT w.question_id
                        FROM unnest(CAST(:wrongQuestionIds AS uuid[])) AS w(question_id)
                        WHERE EXISTS (SELECT 1 FROM guard)
                    )
                    INSERT INTO mistake_records AS m
                        (user_id, question_id, source_attempt_id, last_processed_attempt_id,
                         status, wrong_count, consecutive_correct_count, last_wrong_at,
                         created_at, updated_at)
                    SELECT :userId, w.question_id, :attemptId, :attemptId,
                           'OPEN', 1, 0, :finishedAt, :now, :now
                    FROM wrong w
                    ORDER BY w.question_id
                    ON CONFLICT (user_id, question_id) DO UPDATE SET
                        wrong_count = m.wrong_count + 1,
                        consecutive_correct_count = 0,
                        status = 'OPEN',
                        last_processed_attempt_id = EXCLUDED.last_processed_attempt_id,
                        source_attempt_id = CASE
                            WHEN (EXCLUDED.last_wrong_at, EXCLUDED.source_attempt_id)
                                 > (m.last_wrong_at, m.source_attempt_id)
                            THEN EXCLUDED.source_attempt_id
                            ELSE m.source_attempt_id END,
                        last_wrong_at = GREATEST(m.last_wrong_at, EXCLUDED.last_wrong_at),
                        updated_at = EXCLUDED.updated_at
                    """,
            nativeQuery = true)
    int recordSubmittedAttempt(
            @Param("attemptId") UUID attemptId,
            @Param("userId") UUID userId,
            @Param("finishedAt") Instant finishedAt,
            @Param("wrongQuestionIds") UUID[] wrongQuestionIds,
            @Param("now") Instant now);
}
