package com.masterenglish.api.modules.admin.dto.request;

import com.masterenglish.api.common.validation.NoHtml;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record LockUserRequest(
        @NotBlank @Size(max = 1000) @NoHtml String reason, Instant lockedUntil) {}
