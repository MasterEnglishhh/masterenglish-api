package com.masterenglish.api.modules.vocabulary.repository;

import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface TypingSessionRepository extends JpaRepository<TypingSession, UUID> {
    Optional<TypingSession> findByIdAndUserId(UUID id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM TypingSession s WHERE s.id = :id AND s.userId = :userId")
    Optional<TypingSession> findByIdAndUserIdForUpdate(
            @Param("id") UUID id, @Param("userId") UUID userId);

    List<TypingSession> findByUserIdAndStatusOrderByCompletedAtDesc(UUID userId, String status);

    @org.springframework.data.jpa.repository.Modifying
    @Query(
            value =
                    """
                    DELETE FROM vocab_typing_sessions
                    WHERE id IN (
                        SELECT id FROM vocab_typing_sessions
                        WHERE status = 'IN_PROGRESS' AND started_at < :cutoff
                        LIMIT :limit
                    )
                    """,
            nativeQuery = true)
    int deleteAbandonedInProgressBatch(@Param("cutoff") Instant cutoff, @Param("limit") int limit);

    @Query(
            """
            SELECT COALESCE(MAX(s.score), 0) AS bestScore,
                   COALESCE(MAX(s.wpm), 0) AS bestWpm,
                   COALESCE(AVG(s.accuracyPct), 100.0) AS avgAccuracy,
                   COUNT(s) AS totalSessions
            FROM TypingSession s
            WHERE s.userId = :userId AND s.status = 'COMPLETED'
            """)
    TypingSummaryProjection findCompletedSummaryByUserId(@Param("userId") UUID userId);

    interface TypingSummaryProjection {
        int getBestScore();

        int getBestWpm();

        double getAvgAccuracy();

        long getTotalSessions();
    }
}
