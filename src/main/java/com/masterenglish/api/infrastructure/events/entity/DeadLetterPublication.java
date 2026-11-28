package com.masterenglish.api.infrastructure.events.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** A publication that is no longer retried; rows are only written by the maintenance job. */
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "event_publication_dead_letter")
public class DeadLetterPublication {

    @Id private UUID id;

    @Column(name = "moved_at", nullable = false)
    private Instant movedAt;
}
