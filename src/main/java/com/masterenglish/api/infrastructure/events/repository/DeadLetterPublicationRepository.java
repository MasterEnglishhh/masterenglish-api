package com.masterenglish.api.infrastructure.events.repository;

import com.masterenglish.api.infrastructure.events.entity.DeadLetterPublication;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public interface DeadLetterPublicationRepository
        extends JpaRepository<DeadLetterPublication, UUID> {

    /** Moves FAILED publications that used all their attempts, in one atomic statement. */
    @Modifying
    @Transactional
    @Query(
            value =
                    """
                    WITH moved AS (
                        DELETE FROM event_publication
                        WHERE status = 'FAILED' AND completion_attempts >= :maxAttempts
                        RETURNING id, publication_date, listener_id, serialized_event, event_type,
                                  completion_date, last_resubmission_date, completion_attempts, status
                    )
                    INSERT INTO event_publication_dead_letter
                        (id, publication_date, listener_id, serialized_event, event_type,
                         completion_date, last_resubmission_date, completion_attempts, status)
                    SELECT id, publication_date, listener_id, serialized_event, event_type,
                           completion_date, last_resubmission_date, completion_attempts, status
                    FROM moved
                    ON CONFLICT (id) DO UPDATE SET
                        publication_date = EXCLUDED.publication_date,
                        listener_id = EXCLUDED.listener_id,
                        serialized_event = EXCLUDED.serialized_event,
                        event_type = EXCLUDED.event_type,
                        completion_date = EXCLUDED.completion_date,
                        last_resubmission_date = EXCLUDED.last_resubmission_date,
                        completion_attempts = EXCLUDED.completion_attempts,
                        status = EXCLUDED.status,
                        moved_at = CURRENT_TIMESTAMP
                    """,
            nativeQuery = true)
    int moveExhausted(@Param("maxAttempts") int maxAttempts);

    /** Removes dead-letter rows archived before {@code cutoff}. */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM event_publication_dead_letter WHERE moved_at < :cutoff",
            nativeQuery = true)
    int deleteMovedBefore(@Param("cutoff") Instant cutoff);

    /** Moves one dead-letter row back into {@code event_publication} for resubmission. */
    @Modifying
    @Transactional
    @Query(
            value =
                    """
                    WITH moved AS (
                        DELETE FROM event_publication_dead_letter
                        WHERE id = :id
                        RETURNING id, publication_date, listener_id, serialized_event, event_type
                    )
                    INSERT INTO event_publication
                        (id, publication_date, listener_id, serialized_event, event_type,
                         completion_date, last_resubmission_date, completion_attempts, status)
                    SELECT id, publication_date, listener_id, serialized_event, event_type,
                           NULL, NULL, 0, 'FAILED'
                    FROM moved
                    ON CONFLICT (id) DO NOTHING
                    """,
            nativeQuery = true)
    int requeueById(@Param("id") UUID id);
}
