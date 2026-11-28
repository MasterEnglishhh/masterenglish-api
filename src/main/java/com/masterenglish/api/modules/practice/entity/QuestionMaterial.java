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

/** Read model for stimulus materials attached to a published standalone question. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "question_materials")
public class QuestionMaterial {

    @Id private UUID id;

    @Column(name = "question_id", nullable = false)
    private UUID questionId;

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

    public QuestionMaterial(
            UUID id,
            UUID questionId,
            short position,
            String documentKey,
            String materialType,
            String usageRole,
            UUID mediaId,
            String body) {
        this.id = id;
        this.questionId = questionId;
        this.position = position;
        this.documentKey = documentKey;
        this.materialType = materialType;
        this.usageRole = usageRole;
        this.mediaId = mediaId;
        this.body = body;
    }
}
