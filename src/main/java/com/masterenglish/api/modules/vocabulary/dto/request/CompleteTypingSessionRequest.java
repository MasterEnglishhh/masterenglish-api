package com.masterenglish.api.modules.vocabulary.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public record CompleteTypingSessionRequest(
        @Min(value = 500, message = "Thời lượng phiên chơi không hợp lệ.")
                @Max(value = 7_200_000, message = "Thời lượng phiên chơi vượt giới hạn.")
                long durationMs,
        @Min(value = 1, message = "Số đợt tối thiểu là 1.")
                @Max(value = 1000, message = "Số đợt vượt giới hạn.")
                int waveReached,
        @Min(value = 0, message = "Combo tối đa không được âm.")
                @Max(value = 10_000, message = "Combo tối đa vượt giới hạn.")
                int maxCombo,
        @Min(value = 0, message = "Tổng số phím không được âm.")
                @Max(value = 100_000, message = "Tổng số phím vượt giới hạn.")
                int totalKeystrokes,
        @Min(value = 0, message = "Số phím đúng không được âm.")
                @Max(value = 100_000, message = "Số phím đúng vượt giới hạn.")
                int correctKeystrokes,
        @NotNull(message = "Danh sách kết quả từ không được để trống.")
                @Size(max = 500, message = "Số lượng từ trong phiên vượt giới hạn.")
                List<@Valid ItemInput> items,
        @Min(value = 0, message = "Điểm số không được âm.")
                @Max(value = 5_000_000, message = "Điểm số vượt giới hạn.")
                Integer score) {

    public CompleteTypingSessionRequest(
            long durationMs,
            int waveReached,
            int maxCombo,
            int totalKeystrokes,
            int correctKeystrokes,
            List<ItemInput> items) {
        this(durationMs, waveReached, maxCombo, totalKeystrokes, correctKeystrokes, items, null);
    }

    public record ItemInput(
            @NotNull(message = "Thiếu mã nghĩa từ.") UUID wordSenseId,
            @NotBlank(message = "Thiếu kết quả từ.")
                    @Pattern(regexp = "CLEARED|MISSED", message = "Kết quả từ không hợp lệ.")
                    String outcome,
            @Min(value = 0, message = "Thời gian gõ không được âm.")
                    @Max(value = 600_000, message = "Thời gian gõ vượt giới hạn.")
                    int typedMs,
            @Min(value = 0, message = "Số lỗi không được âm.")
                    @Max(value = 1000, message = "Số lỗi vượt giới hạn.")
                    int mistakes) {}
}
