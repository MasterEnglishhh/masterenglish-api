package com.masterenglish.api.modules.results.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record SaveAnswerRequest(
        UUID selectedOptionId, @NotNull @PositiveOrZero Integer expectedVersion) {}
