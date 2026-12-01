package com.masterenglish.api.modules.aitutor.controller;

import com.masterenglish.api.common.security.*;
import com.masterenglish.api.modules.aitutor.dto.request.*;
import com.masterenglish.api.modules.aitutor.dto.response.*;
import com.masterenglish.api.modules.aitutor.service.AiTutorService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/ai")
@PreAuthorize("hasRole('LEARNER')")
@RequiredArgsConstructor
public class AiTutorController {
    private final AiTutorService tutor;

    @GetMapping("/status")
    public ResponseEntity<TutorStatusResponse> status(@CurrentUser AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(tutor.status(user.getId()));
    }

    @PostMapping("/explain-question")
    public ResponseEntity<TutorResultResponse> explain(
            @CurrentUser AuthenticatedUser user,
            @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody ExplainQuestionRequest body) {
        return response(tutor.explain(user.getId(), key, body));
    }

    @GetMapping("/requests/{id}")
    public ResponseEntity<TutorResultResponse> read(
            @CurrentUser AuthenticatedUser user, @PathVariable UUID id) {
        return response(tutor.read(user.getId(), id));
    }

    @PostMapping("/feedback")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void feedback(
            @CurrentUser AuthenticatedUser user, @Valid @RequestBody TutorFeedbackRequest body) {
        tutor.feedback(user.getId(), body);
    }

    private ResponseEntity<TutorResultResponse> response(TutorResultResponse body) {
        boolean waiting = "PROCESSING".equals(body.status()) || "RESERVED".equals(body.status());
        return ResponseEntity.status(waiting ? 202 : 200)
                .cacheControl(CacheControl.noStore())
                .body(body);
    }
}
