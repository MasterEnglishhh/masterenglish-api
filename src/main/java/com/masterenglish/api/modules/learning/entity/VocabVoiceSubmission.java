package com.masterenglish.api.modules.learning.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "vocab_voice_submissions")
public class VocabVoiceSubmission {

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "word_id", nullable = false, updatable = false)
    private UUID wordId;

    @Column(name = "storage_key", nullable = false, unique = true, length = 500)
    private String storageKey;

    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "duration_ms", nullable = false)
    private int durationMs;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private VoiceReviewStatus status;

    @Column(name = "feedback_note", length = 500)
    private String feedbackNote;

    @Column(name = "reviewed_by")
    private UUID reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public VocabVoiceSubmission(
            UUID id,
            UUID userId,
            UUID wordId,
            String storageKey,
            String mimeType,
            long sizeBytes,
            int durationMs,
            Instant now) {
        this.id = id;
        this.userId = userId;
        this.wordId = wordId;
        this.storageKey = storageKey;
        this.mimeType = mimeType;
        this.sizeBytes = sizeBytes;
        this.durationMs = durationMs;
        this.status = VoiceReviewStatus.PENDING;
        this.createdAt = now.truncatedTo(ChronoUnit.MICROS);
        this.updatedAt = this.createdAt;
    }

    public void replacePendingRecording(
            String newStorageKey,
            String newMimeType,
            long newSizeBytes,
            int newDurationMs,
            Instant now) {
        this.storageKey = newStorageKey;
        this.mimeType = newMimeType;
        this.sizeBytes = newSizeBytes;
        this.durationMs = newDurationMs;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void grade(
            VoiceReviewStatus decision, String feedbackNote, UUID reviewerId, Instant now) {
        this.status = decision;
        this.feedbackNote = feedbackNote;
        this.reviewedBy = reviewerId;
        this.reviewedAt = now;
        this.updatedAt = now;
    }

    @PrePersist
    void onPersist() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (updatedAt == null) {
            updatedAt = createdAt;
        }
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
    }
}
