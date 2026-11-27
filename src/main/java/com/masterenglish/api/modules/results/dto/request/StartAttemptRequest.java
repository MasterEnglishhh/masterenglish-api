package com.masterenglish.api.modules.results.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record StartAttemptRequest(
        @NotNull @Valid SourceRequest source,
        Integer questionCount,
        @Pattern(regexp = "PRACTICE", message = "Only PRACTICE mode is supported.") String mode) {}
