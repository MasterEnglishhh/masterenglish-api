package com.masterenglish.api.modules.vocabulary.controller;

import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.vocabulary.dto.request.CompleteTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.request.StartTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingCompleteResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingStartResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingSummaryResponse;
import com.masterenglish.api.modules.vocabulary.service.TypingSessionService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vocabulary/typing-sessions")
@PreAuthorize("hasRole('LEARNER')")
public class TypingSessionController {

    private final TypingSessionService service;

    public TypingSessionController(TypingSessionService service) {
        this.service = service;
    }

    @PostMapping
    public TypingStartResponse start(
            @CurrentUser AuthenticatedUser currentUser,
            @Valid @RequestBody StartTypingSessionRequest request) {
        return service.startSession(currentUser.getId(), request);
    }

    @PostMapping("/{sessionId}/complete")
    public TypingCompleteResponse complete(
            @CurrentUser AuthenticatedUser currentUser,
            @PathVariable UUID sessionId,
            @Valid @RequestBody CompleteTypingSessionRequest request) {
        return service.completeSession(currentUser.getId(), sessionId, request);
    }

    @GetMapping("/summary")
    public TypingSummaryResponse summary(@CurrentUser AuthenticatedUser currentUser) {
        return service.getSummary(currentUser.getId());
    }
}
