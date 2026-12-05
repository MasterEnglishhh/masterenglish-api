package com.masterenglish.api.modules.vocabulary.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "vocab_game_session_items")
public class VocabGameSessionItem {

  @Id
  private UUID id;

  @Column(name = "session_id", nullable = false)
  private UUID sessionId;

  @Column(name = "word_sense_id", nullable = false)
  private UUID wordSenseId;

  @Column(nullable = false, length = 16)
  private String outcome;

  @Column(name = "response_ms", nullable = false)
  private int responseMs;

  @Column(nullable = false)
  private int mistakes;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  protected VocabGameSessionItem() {}

  public VocabGameSessionItem(
      UUID id, UUID sessionId, UUID wordSenseId, String outcome, int responseMs, int mistakes) {
    this.id = id;
    this.sessionId = sessionId;
    this.wordSenseId = wordSenseId;
    this.outcome = outcome;
    this.responseMs = responseMs;
    this.mistakes = mistakes;
    this.createdAt = Instant.now();
  }
}
