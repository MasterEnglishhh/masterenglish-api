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
    String SEARCH =
            """
        FROM mistake_records m WHERE m.user_id=:userId
        AND (:status='ALL' OR (:status='ACTIVE' AND m.status IN ('OPEN','IMPROVING')) OR m.status=:status)
        AND (:category='' OR m.category=:category) AND (:part=0 OR m.part_number=:part)
        AND (:hasTopic=false OR m.topic_ids @> ARRAY[CAST(:topicId AS uuid)])
        """;

    @Query(
            value = "SELECT m.* " + SEARCH + " ORDER BY m.last_wrong_at DESC,m.id DESC",
            countQuery = "SELECT count(*) " + SEARCH,
            nativeQuery = true)
    org.springframework.data.domain.Page<MistakeRecord> search(
            @Param("userId") UUID userId,
            @Param("status") String status,
            @Param("category") String category,
            @Param("part") int part,
            @Param("hasTopic") boolean hasTopic,
            @Param("topicId") UUID topicId,
            org.springframework.data.domain.Pageable pageable);

    java.util.List<MistakeRecord> findByUserIdAndIdIn(UUID userId, java.util.Collection<UUID> ids);

    @Modifying
    @Query(
            value =
                    """
        INSERT INTO attempt_source_mistakes(attempt_id,user_id,mistake_id)
        SELECT :attemptId,:userId,id FROM mistake_records WHERE user_id=:userId AND id IN (:ids)
        ON CONFLICT (attempt_id,mistake_id) DO UPDATE SET user_id=EXCLUDED.user_id
        """,
            nativeQuery = true)
    int linkAttempt(
            @Param("userId") UUID userId,
            @Param("attemptId") UUID attemptId,
            @Param("ids") java.util.List<UUID> ids);

    @Modifying
    @Query(
            value =
                    "INSERT INTO mistake_processed_attempts(attempt_id,user_id,processed_at) VALUES (:attemptId,:userId,:now) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int claim(
            @Param("attemptId") UUID attemptId,
            @Param("userId") UUID userId,
            @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
            INSERT INTO mistake_records AS m
                (user_id,question_id,source_attempt_id,last_processed_attempt_id,status,wrong_count,
                 consecutive_correct_count,last_wrong_at,source_snapshot_id,last_evaluated_at,
                 last_evaluated_attempt_id,resolved_at,category,part_number,topic_ids,question_prompt,display_number,
                 created_at,updated_at)
            SELECT :userId,r."questionId",(r.source->>'attemptId')::uuid,:attemptId,r.status,r."wrongCount",
                   r."consecutiveCorrectCount",(r.source->>'effectiveFinishedAt')::timestamptz,
                   (r.source->>'snapshotId')::uuid,(r.last->>'effectiveFinishedAt')::timestamptz,
                   (r.last->>'attemptId')::uuid,r."resolvedAt",r.source->>'category',
                   (r.source->>'partNumber')::smallint,
                   ARRAY(SELECT value::uuid FROM jsonb_array_elements_text(r.source->'topicIds')),
                   left(r.source->>'prompt',500),(r.source->>'displayNumber')::int,:now,:now
            FROM jsonb_to_recordset(CAST(:rows AS jsonb)) AS r("questionId" uuid,status text,
                 "wrongCount" int,"consecutiveCorrectCount" int,source jsonb,last jsonb,"resolvedAt" timestamptz)
            ORDER BY r."questionId"
            ON CONFLICT (user_id,question_id) DO UPDATE SET
                source_attempt_id=EXCLUDED.source_attempt_id,last_processed_attempt_id=EXCLUDED.last_processed_attempt_id,
                status=EXCLUDED.status,wrong_count=EXCLUDED.wrong_count,consecutive_correct_count=EXCLUDED.consecutive_correct_count,
                last_wrong_at=EXCLUDED.last_wrong_at,source_snapshot_id=EXCLUDED.source_snapshot_id,
                last_evaluated_at=EXCLUDED.last_evaluated_at,last_evaluated_attempt_id=EXCLUDED.last_evaluated_attempt_id,
                resolved_at=EXCLUDED.resolved_at,category=EXCLUDED.category,part_number=EXCLUDED.part_number,
                topic_ids=EXCLUDED.topic_ids,question_prompt=EXCLUDED.question_prompt,display_number=EXCLUDED.display_number,
                updated_at=EXCLUDED.updated_at
            """,
            nativeQuery = true)
    int applyProjections(
            @Param("userId") UUID userId,
            @Param("attemptId") UUID attemptId,
            @Param("rows") String rows,
            @Param("now") Instant now);
}
