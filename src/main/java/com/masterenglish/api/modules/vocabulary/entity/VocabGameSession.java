package com.masterenglish.api.modules.vocabulary.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "vocab_game_sessions")
public class VocabGameSession {

  @Id
  private UUID id;

  @Column(name = "user_id", nullable = false)
  private UUID userId;

  @Column(name = "deck_id", nullable = false)
  private UUID deckId;

  @Column(name = "game_type", nullable = false, length = 32)
  private String gameType;

  @Column(nullable = false, length = 32)
  private String mode;

  @Column(nullable = false, length = 24)
  private String difficulty;

  @Column(nullable = false, length = 24)
  private String status;

  @Column(nullable = false)
  private int score;

  @Column(name = "accuracy_pct", nullable = false)
  private int accuracyPct;

  @Column(name = "max_combo", nullable = false)
  private int maxCombo;

  @Column(name = "stage_reached", nullable = false)
  private int stageReached;

  @Column(name = "duration_ms", nullable = false)
  private long durationMs;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(name = "metrics_json", columnDefinition = "jsonb", nullable = false)
  private String metricsJson = "{}";

  @Column(name = "started_at", nullable = false)
  private Instant startedAt;

  @Column(name = "completed_at")
  private Instant completedAt;

  protected VocabGameSession() {}

  public VocabGameSession(
      UUID id,
      UUID userId,
      UUID deckId,
      String gameType,
      String mode,
      String difficulty,
      Instant startedAt) {
    this.id = id;
    this.userId = userId;
    this.deckId = deckId;
    this.gameType = gameType;
    this.mode = mode;
    this.difficulty = difficulty;
    this.status = "IN_PROGRESS";
    this.stageReached = 1;
    this.startedAt = startedAt;
  }

  public UUID getId() { return id; }
  public UUID getUserId() { return userId; }
  public UUID getDeckId() { return deckId; }
  public String getGameType() { return gameType; }
  public String getMode() { return mode; }
  public String getDifficulty() { return difficulty; }
  public String getStatus() { return status; }
  public int getScore() { return score; }
  public int getAccuracyPct() { return accuracyPct; }
  public int getMaxCombo() { return maxCombo; }
  public int getStageReached() { return stageReached; }
  public long getDurationMs() { return durationMs; }
  public String getMetricsJson() { return metricsJson; }
  public Instant getStartedAt() { return startedAt; }
  public Instant getCompletedAt() { return completedAt; }

  public void complete(
      int score,
      int accuracyPct,
      int maxCombo,
      int stageReached,
      long durationMs,
      String metricsJson,
      Instant completedAt) {
    this.status = "COMPLETED";
    this.score = score;
    this.accuracyPct = accuracyPct;
    this.maxCombo = maxCombo;
    this.stageReached = stageReached;
    this.durationMs = durationMs;
    this.metricsJson = metricsJson == null || metricsJson.isBlank() ? "{}" : metricsJson;
    this.completedAt = completedAt;
  }
}
