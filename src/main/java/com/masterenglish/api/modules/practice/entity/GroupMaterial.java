package com.masterenglish.api.modules.practice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Read model for materials attached to a published question group. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "group_materials")
public class GroupMaterial {

    @Id private UUID id;

    @Column(name = "group_id", nullable = false)
    private UUID groupId;

    @Column(nullable = false)
    private short position;

    @Column(name = "document_key", nullable = false, length = 32)
    private String documentKey;

    @Column(name = "material_type", nullable = false, length = 16)
    private String materialType;

    @Column(name = "usage_role", nullable = false, length = 20)
    private String usageRole;

    @Column(name = "media_id")
    private UUID mediaId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private String body;

    public GroupMaterial(
            UUID id,
            UUID groupId,
            short position,
            String documentKey,
            String materialType,
            String usageRole,
            UUID mediaId,
            String body) {
        this.id = id;
        this.groupId = groupId;
        this.position = position;
        this.documentKey = documentKey;
        this.materialType = materialType;
        this.usageRole = usageRole;
        this.mediaId = mediaId;
        this.body = body;
    }
}
