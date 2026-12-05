package com.masterenglish.api.modules.vocabulary.service;

import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import com.masterenglish.api.modules.vocabulary.entity.TypingSessionItem;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionItemRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TypingSessionService {

  private final TypingSessionRepository sessionRepository;
  private final TypingSessionItemRepository itemRepository;

  public TypingSessionService(
      TypingSessionRepository sessionRepository,
      TypingSessionItemRepository itemRepository) {
    this.sessionRepository = sessionRepository;
    this.itemRepository = itemRepository;
  }

  @Transactional
  public TypingSession startSession(UUID userId, UUID deckId, String mode, String difficulty) {
    TypingSession session =
        new TypingSession(UUID.randomUUID(), userId, deckId, mode, difficulty, Instant.now());
    return sessionRepository.save(session);
  }

  @Transactional
  public TypingSession completeSession(
      UUID userId,
      UUID sessionId,
      long durationMs,
      int waveReached,
      int maxCombo,
      int totalKeystrokes,
      int correctKeystrokes,
      List<ItemInput> items) {
    TypingSession session =
        sessionRepository
            .findByIdAndUserId(sessionId, userId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));

    if ("COMPLETED".equals(session.getStatus())) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Session already completed");
    }

    Instant now = Instant.now();
    long wallElapsedMs = Duration.between(session.getStartedAt(), now).toMillis();
    if (durationMs < 500 || correctKeystrokes > totalKeystrokes || durationMs > wallElapsedMs + 30000) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid typing session metrics");
    }

    double minutes = Math.max(durationMs / 60000.0, 1.0 / 60.0);
    int wpm = (int) Math.round((correctKeystrokes / 5.0) / minutes);
    if (wpm > 220) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unrealistic WPM detected");
    }

    int accuracy =
        totalKeystrokes <= 0 ? 100 : (int) Math.round((correctKeystrokes * 100.0) / totalKeystrokes);
    int score = Math.max(0, correctKeystrokes * 10 + maxCombo * 5);

    session.complete(score, wpm, accuracy, maxCombo, waveReached, durationMs, Instant.now());
    sessionRepository.save(session);

    if (items != null) {
      for (ItemInput item : items) {
        itemRepository.save(
            new TypingSessionItem(
                UUID.randomUUID(),
                session.getId(),
                item.wordSenseId(),
                item.outcome(),
                item.typedMs(),
                item.mistakes()));
      }
    }
    return session;
  }

  @Transactional(readOnly = true)
  public SummaryResult getSummary(UUID userId) {
    List<TypingSession> completed =
        sessionRepository.findByUserIdAndStatusOrderByCompletedAtDesc(userId, "COMPLETED");
    int bestScore = completed.stream().mapToInt(TypingSession::getScore).max().orElse(0);
    int bestWpm = completed.stream().mapToInt(TypingSession::getWpm).max().orElse(0);
    int avgAccuracy =
        completed.isEmpty()
            ? 100
            : (int) Math.round(completed.stream().mapToInt(TypingSession::getAccuracyPct).average().orElse(100));
    return new SummaryResult(bestScore, bestWpm, avgAccuracy, completed.size());
  }

  public record ItemInput(UUID wordSenseId, String outcome, int typedMs, int mistakes) {}

  public record SummaryResult(int bestScore, int bestWpm, int avgAccuracy, int totalSessions) {}
}
