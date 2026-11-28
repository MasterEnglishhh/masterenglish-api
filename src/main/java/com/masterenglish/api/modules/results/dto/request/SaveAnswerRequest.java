package com.masterenglish.api.modules.results.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record SaveAnswerRequest(
        @JsonProperty(required = true) UUID selectedOptionId,
        @NotNull @PositiveOrZero Integer expectedVersion) {}
