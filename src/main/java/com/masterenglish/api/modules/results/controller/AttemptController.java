package com.masterenglish.api.modules.results.controller;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.pagination.PageRequestUtils;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSubmitResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSummaryResponse;
import com.masterenglish.api.modules.results.dto.response.MediaTicketResponse;
import com.masterenglish.api.modules.results.dto.response.SaveAnswerResponse;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.StartResult;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/attempts")
@PreAuthorize("hasRole('LEARNER')")
public class AttemptController {

    private final AttemptService attempts;

    public AttemptController(AttemptService attempts) {
        this.attempts = attempts;
    }

    @GetMapping
    public PageResponse<AttemptSummaryResponse> list(
            @CurrentUser AuthenticatedUser currentUser,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer partNumber,
            @RequestParam(required = false) UUID topicId,
            @RequestParam(required = false) UUID sourceSetId,
            @RequestParam(required = false)
                    @org.springframework.format.annotation.DateTimeFormat(
                            iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
                    java.time.LocalDate from,
            @RequestParam(required = false)
                    @org.springframework.format.annotation.DateTimeFormat(
                            iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
                    java.time.LocalDate to,
            @RequestParam(required = false) String timezone,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return attempts.listAttempts(
                currentUser.getId(),
                new com.masterenglish.api.modules.results.dto.request.AttemptHistoryQuery(
                        status,
                        sourceType,
                        category,
                        partNumber,
                        topicId,
                        from,
                        to,
                        timezone,
                        sourceSetId),
                PageRequestUtils.of(page, size));
    }

    @PostMapping
    public ResponseEntity<ActiveAttemptResponse> start(
            @CurrentUser AuthenticatedUser currentUser,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody StartAttemptRequest request) {
        StartResult result = attempts.start(currentUser.getId(), idempotencyKey, request);
        if (result.created()) {
            URI location = URI.create("/api/v1/attempts/" + result.attempt().id());
            return ResponseEntity.created(location).body(result.attempt());
        }
        return ResponseEntity.ok(result.attempt());
    }

    @GetMapping("/{attemptId}")
    public ActiveAttemptResponse get(
            @CurrentUser AuthenticatedUser currentUser, @PathVariable UUID attemptId) {
        return attempts.get(currentUser.getId(), attemptId);
    }

    @PutMapping("/{attemptId}/answers/{snapshotId}")
    public SaveAnswerResponse saveAnswer(
            @CurrentUser AuthenticatedUser currentUser,
            @PathVariable UUID attemptId,
            @PathVariable UUID snapshotId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SaveAnswerRequest request) {
        return attempts.saveAnswer(
                currentUser.getId(), attemptId, snapshotId, idempotencyKey, request);
    }

    @PostMapping("/{attemptId}/submit")
    public AttemptSubmitResponse submit(
            @CurrentUser AuthenticatedUser currentUser, @PathVariable UUID attemptId) {
        return attempts.submit(currentUser.getId(), attemptId);
    }

    @GetMapping("/{attemptId}/results")
    public AttemptResultResponse results(
            @CurrentUser AuthenticatedUser currentUser, @PathVariable UUID attemptId) {
        return attempts.results(currentUser.getId(), attemptId);
    }

    @GetMapping("/{attemptId}/media/{mediaAssetId}")
    public ResponseEntity<Void> media(
            @CurrentUser AuthenticatedUser currentUser,
            @PathVariable UUID attemptId,
            @PathVariable UUID mediaAssetId) {
        URI location = attempts.mediaLocation(currentUser.getId(), attemptId, mediaAssetId);
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(location)
                .cacheControl(CacheControl.noStore())
                .header("Referrer-Policy", "no-referrer")
                .build();
    }

    @GetMapping("/{attemptId}/media/{mediaAssetId}/ticket")
    public ResponseEntity<MediaTicketResponse> mediaTicket(
            @CurrentUser AuthenticatedUser currentUser,
            @PathVariable UUID attemptId,
            @PathVariable UUID mediaAssetId) {
        URI location = attempts.mediaLocation(currentUser.getId(), attemptId, mediaAssetId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new MediaTicketResponse(location.toString()));
    }
}
