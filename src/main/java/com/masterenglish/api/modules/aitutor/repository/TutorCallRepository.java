package com.masterenglish.api.modules.aitutor.repository;

import com.masterenglish.api.modules.aitutor.entity.TutorCall;
import java.time.*;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.stereotype.Repository;

@Repository
public interface TutorCallRepository extends JpaRepository<TutorCall, UUID> {
    Optional<TutorCall> findByUserIdAndIdempotencyKey(UUID user, UUID key);

    Optional<TutorCall> findByIdAndUserId(UUID id, UUID user);

    @Query(
            value =
                    "SELECT * FROM ai_requests WHERE status IN ('RESERVED','PROCESSING') AND lease_until<=:now ORDER BY lease_until LIMIT 64",
            nativeQuery = true)
    List<TutorCall> expired(Instant now);

    interface Usage {
        long getRequests();

        long getTokens();

        long getCost();
    }

    @Query(
            value =
                    "SELECT requests, used_tokens+reserved_tokens AS tokens, estimated_cost+reserved_cost AS cost FROM ai_daily_usage WHERE usage_day=:day AND user_id IS NOT DISTINCT FROM CAST(:user AS uuid)",
            nativeQuery = true)
    Optional<Usage> usage(LocalDate day, UUID user);

    @Query(
            value =
                    "SELECT count(*) FROM ai_requests WHERE status IN ('RESERVED','PROCESSING') AND (:global OR user_id=:user)",
            nativeQuery = true)
    long concurrent(UUID user, boolean global);

    @Modifying
    @Query(
            value =
                    "INSERT INTO ai_feedback(request_id,user_id,helpful) VALUES(:id,:user,:helpful) ON CONFLICT(request_id) DO UPDATE SET helpful=EXCLUDED.helpful,updated_at=now()",
            nativeQuery = true)
    int feedback(UUID id, UUID user, boolean helpful);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value =
                    """
                    UPDATE ai_requests
                    SET status = CASE WHEN status = 'PROCESSING' THEN 'UNCERTAIN' ELSE 'FAILED' END,
                        error_code = 'AI_PROVIDER_UNAVAILABLE',
                        input_tokens = CASE WHEN status = 'PROCESSING' THEN reserved_input ELSE input_tokens END,
                        output_tokens = CASE WHEN status = 'PROCESSING' THEN reserved_output ELSE output_tokens END,
                        estimated_cost_micros = CASE WHEN status = 'PROCESSING' THEN reserved_cost_micros ELSE estimated_cost_micros END,
                        completed_at = :now,
                        latency_ms = CASE WHEN started_at IS NOT NULL
                                          THEN GREATEST(0, CAST(EXTRACT(EPOCH FROM (:now - started_at)) * 1000 AS bigint))
                                          ELSE latency_ms END
                    WHERE id = :id
                      AND user_id = :userId
                      AND status IN ('RESERVED', 'PROCESSING')
                      AND lease_until <= :now
                    """,
            nativeQuery = true)
    int expireActiveLease(UUID id, UUID userId, Instant now);
}
