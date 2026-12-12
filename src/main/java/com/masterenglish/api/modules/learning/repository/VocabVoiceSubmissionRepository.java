package com.masterenglish.api.modules.learning.repository;

import com.masterenglish.api.modules.learning.entity.VocabVoiceSubmission;
import com.masterenglish.api.modules.learning.entity.VoiceReviewStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface VocabVoiceSubmissionRepository
        extends JpaRepository<VocabVoiceSubmission, UUID>,
                JpaSpecificationExecutor<VocabVoiceSubmission> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<VocabVoiceSubmission> findByUserIdAndWordIdAndStatus(
            UUID userId, UUID wordId, VoiceReviewStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from VocabVoiceSubmission s where s.id = :id")
    Optional<VocabVoiceSubmission> findByIdForUpdate(@Param("id") UUID id);

    @Modifying
    @Query(
            value =
                    """
            INSERT INTO vocab_voice_upload_limits (user_id, uploaded_at)
            VALUES (:userId, ARRAY[CAST(:now AS timestamptz)])
            ON CONFLICT (user_id) DO UPDATE
            SET uploaded_at = ARRAY(
                SELECT t FROM unnest(vocab_voice_upload_limits.uploaded_at) AS t
                WHERE t > :since
            ) || EXCLUDED.uploaded_at
            WHERE (SELECT count(*) FROM unnest(vocab_voice_upload_limits.uploaded_at) AS t
                   WHERE t > :since) < 30
            """,
            nativeQuery = true)
    int reserveUpload(
            @Param("userId") UUID userId, @Param("now") Instant now, @Param("since") Instant since);

    default Page<VocabVoiceSubmission> findAdminSubmissions(
            VoiceReviewStatus status,
            Set<UUID> wordIds,
            Set<UUID> userIds,
            boolean filtered,
            Pageable pageable) {
        Specification<VocabVoiceSubmission> spec =
                (root, query, cb) -> {
                    List<Predicate> predicates = new ArrayList<>();
                    if (status != null) predicates.add(cb.equal(root.get("status"), status));
                    if (filtered) {
                        List<Predicate> matches = new ArrayList<>();
                        if (!wordIds.isEmpty()) matches.add(root.get("wordId").in(wordIds));
                        if (!userIds.isEmpty()) matches.add(root.get("userId").in(userIds));
                        predicates.add(cb.or(matches.toArray(Predicate[]::new)));
                    }
                    return cb.and(predicates.toArray(Predicate[]::new));
                };
        return findAll(spec, pageable);
    }

    Page<VocabVoiceSubmission> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<VocabVoiceSubmission> findByUserIdAndStatusOrderByCreatedAtDesc(
            UUID userId, VoiceReviewStatus status, Pageable pageable);

    Page<VocabVoiceSubmission> findByUserIdAndWordIdOrderByCreatedAtDesc(
            UUID userId, UUID wordId, Pageable pageable);

    Page<VocabVoiceSubmission> findByUserIdAndWordIdAndStatusOrderByCreatedAtDesc(
            UUID userId, UUID wordId, VoiceReviewStatus status, Pageable pageable);
}
