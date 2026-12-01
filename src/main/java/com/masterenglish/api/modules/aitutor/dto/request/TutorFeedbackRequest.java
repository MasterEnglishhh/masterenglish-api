package com.masterenglish.api.modules.aitutor.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record TutorFeedbackRequest(@NotNull UUID requestId, @NotNull Boolean helpful) {}
