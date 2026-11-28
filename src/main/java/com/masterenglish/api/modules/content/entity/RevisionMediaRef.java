package com.masterenglish.api.modules.content.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "revision_media_refs")
public class RevisionMediaRef {

    @EmbeddedId private RevisionMediaRefId id;

    public RevisionMediaRef(UUID revisionId, UUID mediaId, String usageRole) {
        this.id = new RevisionMediaRefId(revisionId, mediaId, usageRole);
    }

    @Embeddable
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RevisionMediaRefId implements Serializable {

        @Column(name = "revision_id", nullable = false)
        private UUID revisionId;

        @Column(name = "media_id", nullable = false)
        private UUID mediaId;

        @Column(name = "usage_role", nullable = false, length = 20)
        private String usageRole;

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RevisionMediaRefId that)) return false;
            return Objects.equals(revisionId, that.revisionId)
                    && Objects.equals(mediaId, that.mediaId)
                    && Objects.equals(usageRole, that.usageRole);
        }

        @Override
        public int hashCode() {
            return Objects.hash(revisionId, mediaId, usageRole);
        }
    }
}
