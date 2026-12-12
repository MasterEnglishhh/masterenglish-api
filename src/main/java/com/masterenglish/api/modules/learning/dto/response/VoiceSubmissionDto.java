package com.masterenglish.api.modules.learning.dto.response;

import java.time.Instant;
import java.util.UUID;

public record VoiceSubmissionDto(
        UUID id,
        UUID wordId,
        String lemma,
        String ipa,
        String standardAudioUrl,
        String voiceAudioUrl,
        String mimeType,
        long sizeBytes,
        int durationMs,
        String status,
        String feedbackNote,
        Instant reviewedAt,
        Instant createdAt,
        Instant updatedAt) {}
