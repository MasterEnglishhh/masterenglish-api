package com.masterenglish.api.modules.admin.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateAiProcessingPermissionRequest(
        @NotNull Boolean allowed, @NotBlank @Size(max = 500) String reason) {}
