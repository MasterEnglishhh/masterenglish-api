package com.masterenglish.api.modules.vocabulary.controller;

import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.vocabulary.entity.VocabGameSession;
import com.masterenglish.api.modules.vocabulary.service.VocabGameSessionService;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/vocabulary/game-sessions")
@PreAuthorize("hasRole('LEARNER')")
public class VocabGameSessionController {

  private final VocabGameSessionService service;

  public VocabGameSessionController(VocabGameSessionService service) {
    this.service = service;
  }

  @PostMapping
  public StartResponse start(
      @CurrentUser AuthenticatedUser currentUser, @RequestBody StartRequest request) {
    if (request.deckId() == null || request.gameType() == null || request.mode() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing deckId, gameType, or mode");
    }
    VocabGameSession session =
        service.startSession(
            currentUser.getId(),
            request.deckId(),
            request.gameType(),
            request.mode(),
            request.difficulty() == null ? "STANDARD" : request.difficulty());
    return new StartResponse(session.getId(), session.getStartedAt());
  }

  @PostMapping("/{sessionId}/complete")
  public CompleteResponse complete(
      @CurrentUser AuthenticatedUser currentUser,
      @PathVariable UUID sessionId,
      @RequestBody CompleteRequest request) {
    VocabGameSession completed =
        service.completeSession(
            currentUser.getId(),
            sessionId,
            request.durationMs(),
            request.score(),
            request.accuracyPct(),
            request.maxCombo(),
            request.stageReached(),
            request.metrics(),
            request.items());
    return new CompleteResponse(
        completed.getScore(), completed.getAccuracyPct(), completed.getStageReached());
  }

  @GetMapping("/summary")
  public VocabGameSessionService.GameSummaryResult summary(
      @CurrentUser AuthenticatedUser currentUser,
      @RequestParam(required = false) String gameType) {
    return service.getSummary(currentUser.getId(), gameType);
  }

  public record StartRequest(UUID deckId, String gameType, String mode, String difficulty) {}

  public record StartResponse(UUID sessionId, Instant startedAt) {}

  public record CompleteRequest(
      long durationMs,
      int score,
      int accuracyPct,
      int maxCombo,
      int stageReached,
      Map<String, Object> metrics,
      List<VocabGameSessionService.ItemInput> items) {}

  public record CompleteResponse(int score, int accuracyPct, int stageReached) {}
}
