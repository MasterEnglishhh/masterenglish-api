package com.masterenglish.api.modules.vocabulary.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

public record StartTypingSessionRequest(
        @NotNull(message = "Vui lòng chọn bộ thẻ.") UUID deckId,
        @NotBlank(message = "Vui lòng chọn chế độ chơi.")
                @Pattern(
                        regexp = "SPEED_STRIKE|RECALL_RAIN|ENDLESS",
                        message = "Chế độ chơi không hợp lệ.")
                String mode,
        @NotBlank(message = "Vui lòng chọn độ khó.")
                @Pattern(regexp = "RELAXED|STANDARD|HARD", message = "Độ khó không hợp lệ.")
                String difficulty) {}
