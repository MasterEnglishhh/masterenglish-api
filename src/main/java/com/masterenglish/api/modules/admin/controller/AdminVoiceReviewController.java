package com.masterenglish.api.modules.admin.controller;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.events.LearningEvents;
import com.masterenglish.api.common.events.LearningEvents.AdminVoiceSubmissionView;
import com.masterenglish.api.common.events.LearningEvents.VoiceAudioContent;
import com.masterenglish.api.common.pagination.PageRequestUtils;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.admin.dto.request.GradeVoiceSubmissionRequest;
import jakarta.validation.Valid;
import java.util.Objects;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/voice-reviews")
@PreAuthorize("hasRole('CONTENT_ADMIN')")
public class AdminVoiceReviewController {

    private final LearningEvents learningEvents;

    public AdminVoiceReviewController(LearningEvents learningEvents) {
        this.learningEvents =
                Objects.requireNonNull(learningEvents, "learningEvents must not be null");
    }

    @GetMapping
    public PageResponse<AdminVoiceSubmissionView> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        Pageable pageable = PageRequestUtils.of(page, size);
        return learningEvents.findAdminVoiceSubmissions(status, q, pageable);
    }

    @PutMapping("/{id}")
    public AdminVoiceSubmissionView review(
            @PathVariable UUID id,
            @Valid @RequestBody GradeVoiceSubmissionRequest request,
            @CurrentUser AuthenticatedUser currentUser) {
        return learningEvents.reviewVoiceSubmission(
                id,
                currentUser.getId(),
                request.decision(),
                request.feedbackNote(),
                request.expectedUpdatedAt());
    }

    @GetMapping("/{id}/audio")
    public ResponseEntity<ByteArrayResource> streamAudio(@PathVariable UUID id) {
        VoiceAudioContent content = learningEvents.loadAdminVoiceAudio(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mimeType()))
                .contentLength(content.sizeBytes())
                .cacheControl(CacheControl.noStore().cachePrivate())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline()
                                .filename("voice." + extensionFor(content.mimeType()))
                                .build()
                                .toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(new ByteArrayResource(content.bytes()));
    }

    private static String extensionFor(String mimeType) {
        return switch (mimeType) {
            case "audio/webm" -> "webm";
            case "audio/ogg" -> "ogg";
            case "audio/mp4", "audio/x-m4a" -> "m4a";
            case "audio/mpeg" -> "mp3";
            case "audio/wav", "audio/x-wav" -> "wav";
            default -> "bin";
        };
    }
}
