package com.masterenglish.api.modules.learning.controller;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.events.LearningEvents.VoiceAudioContent;
import com.masterenglish.api.common.pagination.PageRequestUtils;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.learning.dto.response.VoiceSubmissionDto;
import com.masterenglish.api.modules.learning.service.VoiceSubmissionService;
import java.util.Objects;
import java.util.UUID;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.data.domain.Pageable;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/vocabulary/voice-submissions")
@PreAuthorize("hasRole('LEARNER')")
public class VoiceSubmissionController {

    private final VoiceSubmissionService voiceSubmissions;

    public VoiceSubmissionController(VoiceSubmissionService voiceSubmissions) {
        this.voiceSubmissions =
                Objects.requireNonNull(voiceSubmissions, "voiceSubmissions must not be null");
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VoiceSubmissionDto> submit(
            @CurrentUser AuthenticatedUser currentUser,
            @RequestParam("wordId") UUID wordId,
            @RequestParam("durationMs") int durationMs,
            @RequestParam("file") MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(voiceSubmissions.submit(currentUser.getId(), wordId, durationMs, file));
    }

    @GetMapping
    public PageResponse<VoiceSubmissionDto> listMySubmissions(
            @CurrentUser AuthenticatedUser currentUser,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) UUID wordId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        Pageable pageable = PageRequestUtils.of(page, size);
        return voiceSubmissions.listMySubmissions(currentUser.getId(), status, wordId, pageable);
    }

    @GetMapping("/{id}/audio")
    public ResponseEntity<ByteArrayResource> streamAudio(
            @CurrentUser AuthenticatedUser currentUser, @PathVariable UUID id) {
        VoiceAudioContent content = voiceSubmissions.loadOwnedAudio(currentUser.getId(), id);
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
