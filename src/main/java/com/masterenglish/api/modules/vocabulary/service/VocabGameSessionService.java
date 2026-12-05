package com.masterenglish.api.modules.vocabulary.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.modules.vocabulary.entity.VocabGameSession;
import com.masterenglish.api.modules.vocabulary.entity.VocabGameSessionItem;
import com.masterenglish.api.modules.vocabulary.repository.VocabGameSessionItemRepository;
import com.masterenglish.api.modules.vocabulary.repository.VocabGameSessionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VocabGameSessionService {

  private static final Set<String> VALID_GAMES =
      Set.of("WORD_STRIKE", "MATCH_MADNESS", "VOCAB_BOSS_RUSH");

  private final VocabGameSessionRepository sessionRepository;
  private final VocabGameSessionItemRepository itemRepository;
  private final ObjectMapper objectMapper;

  public VocabGameSessionService(
      VocabGameSessionRepository sessionRepository,
      VocabGameSessionItemRepository itemRepository,
      ObjectMapper objectMapper) {
    this.sessionRepository = sessionRepository;
    this.itemRepository = itemRepository;
    this.objectMapper = objectMapper;
  }

  @Transactional
  public VocabGameSession startSession(
      UUID userId, UUID deckId, String gameType, String mode, String difficulty) {
    if (!VALID_GAMES.contains(gameType)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported gameType");
    }
    return sessionRepository.save(
        new VocabGameSession(
            UUID.randomUUID(), userId, deckId, gameType, mode, difficulty, Instant.now()));
  }

  @Transactional
  public VocabGameSession completeSession(
      UUID userId,
      UUID sessionId,
      long durationMs,
      int score,
      int accuracyPct,
      int maxCombo,
      int stageReached,
      Map<String, Object> metrics,
      List<ItemInput> items) {
    VocabGameSession session =
        sessionRepository
            .findByIdAndUserId(sessionId, userId)
            .orElseThrow(
                () -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Game session not found"));

    if ("COMPLETED".equals(session.getStatus())) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Game session already completed");
    }

    Instant now = Instant.now();
    long wallElapsedMs = Duration.between(session.getStartedAt(), now).toMillis();
    if (durationMs < 500 || durationMs > wallElapsedMs + 30000 || accuracyPct < 0 || accuracyPct > 100) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid session metrics");
    }

    validateGameAntiCheat(session.getGameType(), durationMs, stageReached, metrics, items);

    String metricsJson = serializeMetrics(metrics);
    int safeScore = Math.max(0, Math.min(score, 500000));
    session.complete(safeScore, accuracyPct, Math.max(0, maxCombo), Math.max(1, stageReached), durationMs, metricsJson, now);
    sessionRepository.save(session);

    if (items != null) {
      for (ItemInput item : items) {
        itemRepository.save(
            new VocabGameSessionItem(
                UUID.randomUUID(),
                session.getId(),
                item.wordSenseId(),
                item.outcome(),
                Math.max(0, item.responseMs()),
                Math.max(0, item.mistakes())));
      }
    }
    return session;
  }

  @Transactional(readOnly = true)
  public GameSummaryResult getSummary(UUID userId, String gameType) {
    List<VocabGameSession> completed =
        gameType != null && VALID_GAMES.contains(gameType)
            ? sessionRepository.findByUserIdAndGameTypeAndStatusOrderByCompletedAtDesc(
                userId, gameType, "COMPLETED")
            : sessionRepository.findByUserIdAndStatusOrderByCompletedAtDesc(userId, "COMPLETED");

    int bestScore = completed.stream().mapToInt(VocabGameSession::getScore).max().orElse(0);
    int bestStage = completed.stream().mapToInt(VocabGameSession::getStageReached).max().orElse(0);
    int avgAccuracy =
        completed.isEmpty()
            ? 100
            : (int) Math.round(
                completed.stream().mapToInt(VocabGameSession::getAccuracyPct).average().orElse(100));
    return new GameSummaryResult(bestScore, bestStage, avgAccuracy, completed.size());
  }

  private void validateGameAntiCheat(
      String gameType,
      long durationMs,
      int stageReached,
      Map<String, Object> metrics,
      List<ItemInput> items) {
    if ("WORD_STRIKE".equals(gameType) && metrics != null) {
      Object wpmObj = metrics.get("wpm");
      if (wpmObj instanceof Number num && num.intValue() > 220) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unrealistic WPM detected");
      }
    } else if ("MATCH_MADNESS".equals(gameType) && items != null && !items.isEmpty()) {
      long cleared = items.stream().filter(i -> "CLEARED".equals(i.outcome())).count();
      if (cleared > 5 && durationMs / cleared < 280) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unrealistic match speed");
      }
    } else if ("VOCAB_BOSS_RUSH".equals(gameType) && stageReached > 5) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid Boss Rush floor");
    }
  }

  private String serializeMetrics(Map<String, Object> metrics) {
    if (metrics == null || metrics.isEmpty()) return "{}";
    try {
      return objectMapper.writeValueAsString(metrics);
    } catch (Exception ex) {
      return "{}";
    }
  }

  public record ItemInput(UUID wordSenseId, String outcome, int responseMs, int mistakes) {}

  public record GameSummaryResult(int bestScore, int bestStage, int avgAccuracy, int totalSessions) {}
}
