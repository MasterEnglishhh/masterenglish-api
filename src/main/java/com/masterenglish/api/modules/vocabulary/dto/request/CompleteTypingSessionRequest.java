package com.masterenglish.api.modules.vocabulary.dto.request;

import java.util.List;
import java.util.UUID;

public record CompleteTypingSessionRequest(
        long durationMs,
        int waveReached,
        int maxCombo,
        int totalKeystrokes,
        int correctKeystrokes,
        List<ItemInput> items) {

    public record ItemInput(UUID wordSenseId, String outcome, int typedMs, int mistakes) {}
}
