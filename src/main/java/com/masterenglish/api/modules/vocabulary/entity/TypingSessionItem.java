package com.masterenglish.api.modules.vocabulary.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vocab_typing_session_items")
public class TypingSessionItem {

    @Id private UUID id;

    @Column(name = "session_id", nullable = false)
    private UUID sessionId;

    @Column(name = "word_sense_id", nullable = false)
    private UUID wordSenseId;

    @Column(nullable = false, length = 16)
    private String outcome;

    @Column(name = "typed_ms", nullable = false)
    private int typedMs;

    @Column(nullable = false)
    private int mistakes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected TypingSessionItem() {}

    public TypingSessionItem(
            UUID id, UUID sessionId, UUID wordSenseId, String outcome, int typedMs, int mistakes) {
        this(id, sessionId, wordSenseId, outcome, typedMs, mistakes, Instant.now());
    }

    public TypingSessionItem(
            UUID id,
            UUID sessionId,
            UUID wordSenseId,
            String outcome,
            int typedMs,
            int mistakes,
            Instant createdAt) {
        this.id = id;
        this.sessionId = sessionId;
        this.wordSenseId = wordSenseId;
        this.outcome = outcome;
        this.typedMs = typedMs;
        this.mistakes = mistakes;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getSessionId() {
        return sessionId;
    }

    public UUID getWordSenseId() {
        return wordSenseId;
    }

    public String getOutcome() {
        return outcome;
    }

    public int getTypedMs() {
        return typedMs;
    }

    public int getMistakes() {
        return mistakes;
    }
}
