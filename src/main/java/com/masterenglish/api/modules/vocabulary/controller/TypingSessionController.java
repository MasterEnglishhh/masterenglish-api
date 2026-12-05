package com.masterenglish.api.modules.vocabulary.controller;

import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import com.masterenglish.api.modules.vocabulary.service.TypingSessionService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/vocabulary/typing-sessions")
@PreAuthorize("hasRole('LEARNER')")
public class TypingSessionController {

  private final TypingSessionService service;

  public TypingSessionController(TypingSessionService service) {
    this.service = service;
  }

  @PostMapping
  public StartResponse start(
      @CurrentUser AuthenticatedUser currentUser, @RequestBody StartRequest request) {
    if (request.deckId() == null || request.mode() == null || request.difficulty() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing deckId, mode, or difficulty");
    }
    TypingSession session =
        service.startSession(
            currentUser.getId(), request.deckId(), request.mode(), request.difficulty());
    return new StartResponse(session.getId(), session.getStartedAt());
  }

  @PostMapping("/{sessionId}/complete")
  public CompleteResponse complete(
      @CurrentUser AuthenticatedUser currentUser,
      @PathVariable UUID sessionId,
      @RequestBody CompleteRequest request) {
    TypingSession completed =
        service.completeSession(
            currentUser.getId(),
            sessionId,
            request.durationMs(),
            request.waveReached(),
            request.maxCombo(),
            request.totalKeystrokes(),
            request.correctKeystrokes(),
            request.items());
    return new CompleteResponse(
        completed.getScore(), completed.getWpm(), completed.getAccuracyPct());
  }

  @GetMapping("/summary")
  public TypingSessionService.SummaryResult summary(@CurrentUser AuthenticatedUser currentUser) {
    return service.getSummary(currentUser.getId());
  }

  public record StartRequest(UUID deckId, String mode, String difficulty) {}

  public record StartResponse(UUID sessionId, Instant startedAt) {}

  public record CompleteRequest(
      long durationMs,
      int waveReached,
      int maxCombo,
      int totalKeystrokes,
      int correctKeystrokes,
      List<TypingSessionService.ItemInput> items) {}

  public record CompleteResponse(int score, int wpm, int accuracyPct) {}
}
