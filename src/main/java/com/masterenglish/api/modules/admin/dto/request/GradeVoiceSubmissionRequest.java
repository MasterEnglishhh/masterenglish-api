package com.masterenglish.api.modules.admin.dto.request;

import com.masterenglish.api.common.validation.NoHtml;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record GradeVoiceSubmissionRequest(
        @NotBlank(message = "Review decision is required.") String decision,
        @Size(max = 500, message = "Feedback note must not exceed 500 characters.")
                @NoHtml(message = "Feedback note must not contain HTML.")
                String feedbackNote,
        @NotNull Instant expectedUpdatedAt) {}
