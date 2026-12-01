package com.masterenglish.api.infrastructure.ai;

import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.config.AiProperties;
import java.nio.charset.StandardCharsets;

final class AiProviderRequestLimits {
    private static final int MESSAGE_FRAMING_ALLOWANCE = 128;

    private AiProviderRequestLimits() {}

    static void validate(
            AiProperties limits, int requestBytes, String system, String user, int schemaBytes) {
        if (requestBytes > limits.maxRequestBytes()) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE",
                    false,
                    "Serialized AI provider request exceeds the byte limit.");
        }
        // Conservative estimate for byte-based tokenization, with protocol framing allowance.
        // Not a tokenizer or a provider billing guarantee; quota reserves the configured maximum.
        long estimatedInput =
                (long) utf8Bytes(system)
                        + utf8Bytes(user)
                        + schemaBytes
                        + MESSAGE_FRAMING_ALLOWANCE;
        if (estimatedInput > limits.maxInputTokens()) {
            throw new AiGeneration.Failure(
                    "AI_CONTEXT_UNAVAILABLE",
                    false,
                    "AI provider input exceeds the token budget estimate.");
        }
    }

    private static int utf8Bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }
}
