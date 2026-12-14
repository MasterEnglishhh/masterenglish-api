package com.masterenglish.api.modules.content.repository;

import com.masterenglish.api.modules.content.entity.AuditLog;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    java.util.Optional<AuditLog> findFirstByActionAndEntityTypeAndEntityIdOrderByCreatedAtDesc(
            String action, String entityType, UUID entityId);

    @org.springframework.data.jpa.repository.Query(
            value =
                    """
            SELECT a FROM AuditLog a
            WHERE (:entityType IS NULL OR a.entityType = :entityType)
              AND (:searchPattern IS NULL OR LOWER(a.action) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(COALESCE(a.reason, '')) LIKE :searchPattern ESCAPE '\\')
            """,
            countQuery =
                    """
            SELECT count(a) FROM AuditLog a
            WHERE (:entityType IS NULL OR a.entityType = :entityType)
              AND (:searchPattern IS NULL OR LOWER(a.action) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(COALESCE(a.reason, '')) LIKE :searchPattern ESCAPE '\\')
            """)
    org.springframework.data.domain.Page<AuditLog> findAuditLogs(
            @org.springframework.data.repository.query.Param("searchPattern") String searchPattern,
            @org.springframework.data.repository.query.Param("entityType") String entityType,
            org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<AuditLog> findByEntityTypeIn(
            java.util.Collection<String> entityTypes,
            org.springframework.data.domain.Pageable pageable);
}
