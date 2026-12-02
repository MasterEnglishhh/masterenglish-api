package com.masterenglish.api.modules.aitutor.dto.request;

import jakarta.validation.constraints.*;
import java.util.UUID;

public record ExplainQuestionRequest(
        @NotNull UUID attemptId,
        @NotNull UUID snapshotId,
        @NotNull Intent intent,
        @NotNull @Pattern(regexp = "vi") String language) {
    public enum Intent {
        EXPLAIN_MISTAKE,
        EXPLAIN_CORRECT,
        EXPLAIN_OPTIONS,
        EXPLAIN_CONCEPT
    }
}
