package com.masterenglish.api.modules.content.repository;

import com.masterenglish.api.modules.content.entity.MediaAsset;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface MediaAssetRepository extends JpaRepository<MediaAsset, UUID> {

    @org.springframework.data.jpa.repository.Lock(
            jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT m FROM MediaAsset m WHERE m.id = :id")
    java.util.Optional<MediaAsset> findByIdForUpdate(
            @org.springframework.data.repository.query.Param("id") UUID id);

    @Query("SELECT coalesce(sum(m.fileSizeBytes), 0) FROM MediaAsset m WHERE m.status = 'READY'")
    long sumReadyBytes();

    long countByStatus(String status);

    java.util.List<MediaAsset> findByPurposeAndStatusAndOriginalFilename(
            String purpose, String status, String originalFilename);

    @Query(
            """
            SELECT m FROM MediaAsset m
            WHERE (m.uploadedBy = :actor OR (m.purpose = 'CONTENT' AND m.status = 'READY'))
              AND (:mediaType = '' OR m.mediaType = :mediaType)
              AND lower(m.originalFilename) LIKE :pattern ESCAPE '\\'
            ORDER BY m.createdAt DESC, m.id DESC
            """)
    org.springframework.data.domain.Page<MediaAsset> findVisible(
            @Param("actor") UUID actor,
            @Param("mediaType") String mediaType,
            @Param("pattern") String pattern,
            org.springframework.data.domain.Pageable pageable);

    @Query(
            value =
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM revision_media_refs rmr
                        JOIN content_revisions cr ON cr.id = rmr.revision_id
                        JOIN content_items ci ON ci.id = cr.content_item_id
                        WHERE rmr.media_id = :mediaId
                          AND ci.access_revoked_at IS NOT NULL
                    )
                    """,
            nativeQuery = true)
    boolean isMediaAccessRevoked(@Param("mediaId") UUID mediaId);
}
