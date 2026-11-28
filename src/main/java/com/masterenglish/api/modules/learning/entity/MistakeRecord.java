package com.masterenglish.api.modules.learning.entity;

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

@Immutable
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "mistake_records")
public class MistakeRecord {

    @Id private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "question_id", nullable = false)
    private UUID questionId;

    @Column(name = "source_attempt_id", nullable = false)
    private UUID sourceAttemptId;

    @Column(name = "last_processed_attempt_id", nullable = false)
    private UUID lastProcessedAttemptId;

    @Column(name = "status", nullable = false, length = 16)
    private String status;

    @Column(name = "wrong_count", nullable = false)
    private int wrongCount;

    @Column(name = "consecutive_correct_count", nullable = false)
    private int consecutiveCorrectCount;

    @Column(name = "last_wrong_at", nullable = false)
    private Instant lastWrongAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
