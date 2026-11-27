package com.masterenglish.api.modules.results.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** Read-only header entity for {@code attempts}; mutations use explicit native queries. */
@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "attempts")
public class Attempt {

    @Id private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(nullable = false, length = 16)
    private String category;

    @Column(name = "source_type", nullable = false, length = 24)
    private String sourceType;

    @Column(name = "source_set_id")
    private UUID sourceSetId;

    @Column(name = "source_topic_id")
    private UUID sourceTopicId;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "total_count", nullable = false)
    private int totalCount;

    @Column(name = "attempt_mode", nullable = false, length = 16)
    private String attemptMode;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "last_active_at", nullable = false)
    private Instant lastActiveAt;

    @Column(name = "deadline_at")
    private Instant deadlineAt;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "correct_count")
    private Integer correctCount;

    @Version private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
