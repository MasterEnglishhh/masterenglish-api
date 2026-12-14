package com.masterenglish.api.modules.content.repository;

import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.repository.fragment.ContentRevisionLocking;
import com.masterenglish.api.modules.content.repository.fragment.PronunciationOperations;
import com.masterenglish.api.modules.content.repository.fragment.PublishedContentOperations;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface ContentRevisionRepository
        extends JpaRepository<ContentRevision, UUID>,
                ContentRevisionLocking,
                PublishedContentOperations,
                PronunciationOperations {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM ContentRevision r WHERE r.id=:id")
    Optional<ContentRevision> findByIdForUpdate(@Param("id") UUID id);

    Optional<ContentRevision> findByContentItemIdAndVersionNo(UUID contentItemId, int versionNo);

    List<ContentRevision> findByContentItemIdInAndVersionNo(
            Collection<UUID> itemIds, int versionNo);

    @Query(
            "SELECT coalesce(max(r.versionNo), 0) FROM ContentRevision r WHERE r.contentItemId = :contentItemId")
    int findMaxVersionNoByContentItemId(@Param("contentItemId") UUID contentItemId);

    List<ContentRevision> findByContentItemIdOrderByVersionNoDesc(UUID contentItemId);

    /** Câu hỏi khai mình thuộc nhóm (mô hình M05), theo bất kỳ revision nào. */
    @Query(
            value =
                    """
                    SELECT DISTINCT r.content_item_id
                    FROM content_revisions r
                    JOIN content_items i ON i.id = r.content_item_id
                    WHERE i.content_type = 'QUESTION' AND NOT i.is_archived
                      AND COALESCE(r.snapshot -> 'data', r.snapshot) -> 'group' ->> 'group_id' = :groupId
                    """,
            nativeQuery = true)
    List<UUID> findQuestionIdsNamingGroup(@Param("groupId") String groupId);

    interface GroupQuestionProjection {
        String getGroupId();

        UUID getQuestionId();
    }

    @Query(
            value =
                    """
                    SELECT DISTINCT
                        COALESCE(r.snapshot -> 'data', r.snapshot) -> 'group' ->> 'group_id' AS "groupId",
                        r.content_item_id AS "questionId"
                    FROM content_revisions r
                    JOIN content_items i ON i.id = r.content_item_id
                    WHERE i.content_type = 'QUESTION' AND NOT i.is_archived
                      AND COALESCE(r.snapshot -> 'data', r.snapshot) -> 'group' ->> 'group_id' IN (:groupIds)
                    """,
            nativeQuery = true)
    List<GroupQuestionProjection> findQuestionIdsNamingGroups(
            @Param("groupIds") Collection<String> groupIds);

    @Query(
            value =
                    """
                    SELECT DISTINCT ON (r.content_item_id) r.*
                    FROM content_revisions r
                    WHERE r.content_item_id IN (:itemIds)
                    ORDER BY r.content_item_id, r.version_no DESC
                    """,
            nativeQuery = true)
    List<ContentRevision> findLatestByContentItemIds(@Param("itemIds") Collection<UUID> itemIds);

    org.springframework.data.domain.Page<ContentRevision> findByContentItemId(
            UUID contentItemId, org.springframework.data.domain.Pageable pageable);

    boolean existsByContentItemIdAndStatus(UUID contentItemId, String status);

    boolean existsByContentItemIdAndStatusNot(UUID contentItemId, String status);

    @Query(
            value =
                    """
                    SELECT r.content_item_id
                    FROM content_revisions r
                    WHERE COALESCE(r.snapshot -> 'data', r.snapshot) -> 'senses'
                          @> CAST(:probe AS jsonb)
                    LIMIT 1
                    """,
            nativeQuery = true)
    Optional<UUID> findOwnerItemIdBySenseProbe(@Param("probe") String probe);

    @Query(
            value =
                    """
                    SELECT r.content_item_id
                    FROM content_revisions r
                    WHERE COALESCE(r.snapshot -> 'data', r.snapshot) -> 'senses'
                          @> CAST(:probe AS jsonb)
                    LIMIT 1
                    """,
            nativeQuery = true)
    Optional<UUID> findOwnerItemIdByExampleProbe(@Param("probe") String probe);

    @Query(
            value =
                    """
                    SELECT r.snapshot
                    FROM content_revisions r
                    WHERE r.content_item_id = :itemId
                      AND COALESCE(r.snapshot -> 'data', r.snapshot) -> 'senses'
                          @> CAST(:probe AS jsonb)
                    LIMIT 1
                    """,
            nativeQuery = true)
    Optional<String> findSnapshotContainingExample(
            @Param("itemId") UUID itemId, @Param("probe") String probe);

    long countByStatus(String status);

    @Query(
            value = "SELECT count(*) > 0 FROM revision_media_refs WHERE revision_id = :revisionId",
            nativeQuery = true)
    boolean hasRevisionMediaRefs(@Param("revisionId") UUID revisionId);

    String REQUIRED_TUTOR_REVISIONS =
            """
                    WITH RECURSIVE required_revisions(revision_id) AS (
                        SELECT DISTINCT unnest(CAST(:revisionIds AS uuid[]))
                        UNION
                        SELECT dependency.child_revision_id
                        FROM revision_dependencies dependency
                        JOIN required_revisions parent
                          ON parent.revision_id = dependency.parent_revision_id
                    )
                    """;

    @Query(
            value =
                    REQUIRED_TUTOR_REVISIONS
                            + """
                    SELECT NOT EXISTS (
                        SELECT 1
                        FROM required_revisions requested
                        WHERE NOT EXISTS (
                                  SELECT 1
                                  FROM content_revisions revision
                                  JOIN content_items item ON item.id = revision.content_item_id
                                  WHERE revision.id = requested.revision_id
                                    AND revision.status = 'PUBLISHED'
                                    AND item.is_archived = false
                                    AND item.access_revoked_at IS NULL)
                           OR NOT EXISTS (
                                  SELECT 1
                                  FROM content_source_links links
                                  WHERE links.revision_id = requested.revision_id)
                           OR EXISTS (
                                  SELECT 1
                                  FROM content_source_links links
                                  LEFT JOIN content_sources source ON source.id = links.source_id
                                  WHERE links.revision_id = requested.revision_id
                                    AND (source.id IS NULL
                                         OR source.status <> 'ACTIVE'
                                         OR source.ai_processing_allowed = false))
                           OR EXISTS (
                                  SELECT 1 FROM revision_media_refs media_ref
                                  LEFT JOIN media_assets asset ON asset.id = media_ref.media_id
                                  LEFT JOIN content_sources media_source ON media_source.id = asset.source_id
                                  WHERE media_ref.revision_id = requested.revision_id
                                    AND (asset.status IS DISTINCT FROM 'READY'
                                         OR media_source.status IS DISTINCT FROM 'ACTIVE'
                                         OR media_source.ai_processing_allowed IS NOT TRUE))
                    )
                    """,
            nativeQuery = true)
    boolean areAllTutorProcessingAllowed(@Param("revisionIds") UUID[] revisionIds);

    @Query(
            value =
                    REQUIRED_TUTOR_REVISIONS
                            + """
            SELECT item.id FROM content_items item
            WHERE item.id IN (
                SELECT revision.content_item_id FROM content_revisions revision
                JOIN required_revisions needed ON needed.revision_id = revision.id
            )
            ORDER BY item.id FOR SHARE OF item
            """,
            nativeQuery = true)
    java.util.List<UUID> lockTutorItems(@Param("revisionIds") UUID[] revisionIds);

    @Query(
            value =
                    REQUIRED_TUTOR_REVISIONS
                            + """
            SELECT asset.id FROM media_assets asset
            WHERE asset.id IN (
                SELECT ref.media_id FROM revision_media_refs ref
                JOIN required_revisions needed ON needed.revision_id = ref.revision_id
            )
            ORDER BY asset.id FOR SHARE OF asset
            """,
            nativeQuery = true)
    java.util.List<UUID> lockTutorMedia(@Param("revisionIds") UUID[] revisionIds);

    @Query(
            value =
                    REQUIRED_TUTOR_REVISIONS
                            + """
            SELECT source.id FROM content_sources source
            WHERE source.id IN (
                SELECT link.source_id FROM content_source_links link
                JOIN required_revisions needed ON needed.revision_id = link.revision_id
                UNION
                SELECT asset.source_id FROM media_assets asset
                JOIN revision_media_refs ref ON ref.media_id = asset.id
                JOIN required_revisions needed ON needed.revision_id = ref.revision_id
            )
            ORDER BY source.id FOR SHARE OF source
            """,
            nativeQuery = true)
    java.util.List<UUID> lockTutorSources(@Param("revisionIds") UUID[] revisionIds);

    interface Asset {
        UUID getWordId();

        String getBucket();

        String getKey();
    }

    interface RevisionAsset {
        UUID getRevisionId();

        UUID getWordId();

        String getBucket();

        String getKey();
    }

    interface SenseAsset {
        UUID getRevisionId();

        String getSenseId();

        UUID getWordId();

        String getBucket();

        String getKey();
    }

    interface RevisionSnapshotRow {
        UUID getRevisionId();

        UUID getItemId();

        String getSnapshot();
    }

    @Query(
            value =
                    """
                    SELECT count(*)
                    FROM content_revisions r
                    JOIN content_items i ON i.id = r.content_item_id
                    WHERE r.status = :status AND NOT i.is_archived
                    """,
            nativeQuery = true)
    long countActiveByStatus(@Param("status") String status);
}
