package com.masterenglish.api.modules.learning.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.events.LearningEvents.AdminVoiceSubmissionView;
import com.masterenglish.api.common.events.LearningEvents.VoiceAudioContent;
import com.masterenglish.api.modules.learning.dto.response.VoiceSubmissionDto;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

public interface VoiceSubmissionService {

    VoiceSubmissionDto submit(UUID userId, UUID wordId, int durationMs, MultipartFile file);

    PageResponse<VoiceSubmissionDto> listMySubmissions(
            UUID userId, String status, UUID wordId, Pageable pageable);

    VoiceAudioContent loadOwnedAudio(UUID userId, UUID submissionId);

    PageResponse<AdminVoiceSubmissionView> listAdminSubmissions(
            String status, String query, Pageable pageable);

    AdminVoiceSubmissionView reviewSubmission(
            UUID submissionId,
            UUID reviewerId,
            String decision,
            String feedbackNote,
            Instant expectedUpdatedAt);

    VoiceAudioContent loadAdminAudio(UUID submissionId);
}
