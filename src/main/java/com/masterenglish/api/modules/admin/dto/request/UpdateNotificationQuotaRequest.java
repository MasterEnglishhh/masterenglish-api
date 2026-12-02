package com.masterenglish.api.modules.admin.dto.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record UpdateNotificationQuotaRequest(
        @NotNull @Min(0) @Max(100) Integer userDailyEmailLimit,
        @NotNull @Min(0) @Max(1000) Integer userDailyInAppLimit,
        @NotNull @Min(0) @Max(1000000) Integer globalDailyEmailLimit) {}
