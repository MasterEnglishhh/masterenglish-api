package com.masterenglish.api.modules.vocabulary.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vocab_typing_sessions")
public class TypingSession {

    @Id private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "deck_id", nullable = false)
    private UUID deckId;

    @Column(nullable = false, length = 32)
    private String mode;

    @Column(nullable = false, length = 24)
    private String difficulty;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(nullable = false)
    private int score;

    @Column(nullable = false)
    private int wpm;

    @Column(name = "accuracy_pct", nullable = false)
    private int accuracyPct = 100;

    @Column(name = "max_combo", nullable = false)
    private int maxCombo;

    @Column(name = "wave_reached", nullable = false)
    private int waveReached = 1;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected TypingSession() {}

    public TypingSession(
            UUID id, UUID userId, UUID deckId, String mode, String difficulty, Instant startedAt) {
        this.id = id;
        this.userId = userId;
        this.deckId = deckId;
        this.mode = mode;
        this.difficulty = difficulty;
        this.status = "IN_PROGRESS";
        this.accuracyPct = 100;
        this.waveReached = 1;
        this.startedAt = startedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getDeckId() {
        return deckId;
    }

    public String getMode() {
        return mode;
    }

    public String getDifficulty() {
        return difficulty;
    }

    public String getStatus() {
        return status;
    }

    public int getScore() {
        return score;
    }

    public int getWpm() {
        return wpm;
    }

    public int getAccuracyPct() {
        return accuracyPct;
    }

    public int getMaxCombo() {
        return maxCombo;
    }

    public int getWaveReached() {
        return waveReached;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public void complete(
            int score,
            int wpm,
            int accuracyPct,
            int maxCombo,
            int waveReached,
            long durationMs,
            Instant completedAt) {
        this.status = "COMPLETED";
        this.score = score;
        this.wpm = wpm;
        this.accuracyPct = accuracyPct;
        this.maxCombo = maxCombo;
        this.waveReached = waveReached;
        this.durationMs = durationMs;
        this.completedAt = completedAt;
    }
}
