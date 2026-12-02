package com.masterenglish.api.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;

/**
 * Narrow port to a configured LLM provider.
 *
 * <p>The {@code context} argument is an already-sanitized prompt envelope. Callers must never put
 * account, attempt, snapshot, revision, or other persistence identifiers in it.
 */
public interface AiGeneration {

    boolean available();

    Result generate(JsonNode context, String intent, UUID correlationId);

    /** Validate and prepare a provider call without making a network request. */
    default Prepared prepare(JsonNode context, String intent, UUID correlationId) {
        return () -> generate(context, intent, correlationId);
    }

    @FunctionalInterface
    interface Prepared {
        Result send();
    }

    record Result(
            JsonNode answer,
            String provider,
            String model,
            String promptVersion,
            int inputTokens,
            int outputTokens,
            String providerRequestId,
            String finishReason) {
        public Result {
            if (answer == null || !answer.isObject()) {
                throw new IllegalArgumentException("AI answer must be a JSON object.");
            }
            if (blank(provider) || blank(model) || blank(promptVersion)) {
                throw new IllegalArgumentException("AI response metadata must not be blank.");
            }
            if (inputTokens < 0 || outputTokens < 0) {
                throw new IllegalArgumentException("AI token usage must not be negative.");
            }
        }

        public Result(
                JsonNode answer,
                String provider,
                String model,
                String promptVersion,
                int inputTokens,
                int outputTokens) {
            this(answer, provider, model, promptVersion, inputTokens, outputTokens, null, null);
        }
    }

    /**
     * A provider outcome safe for the request lifecycle to persist. {@code uncertain} means the
     * external provider might have accepted or billed the request, so the caller must not retry or
     * release its reservation automatically.
     */
    final class Failure extends RuntimeException {
        private final String code;
        private final boolean uncertain;
        private final Result measuredUsage;

        public Failure(String code, boolean uncertain, String message) {
            this(code, uncertain, message, null, null);
        }

        public Failure(String code, boolean uncertain, String message, Throwable cause) {
            this(code, uncertain, message, cause, null);
        }

        public Failure(String code, String message, Result measuredUsage) {
            this(code, false, message, null, measuredUsage);
        }

        private Failure(
                String code,
                boolean uncertain,
                String message,
                Throwable cause,
                Result measuredUsage) {
            super(message, cause);
            this.code = requireCode(code);
            this.uncertain = uncertain;
            this.measuredUsage = measuredUsage;
        }

        public Result measuredUsage() {
            return measuredUsage;
        }

        public String code() {
            return code;
        }

        public boolean uncertain() {
            return uncertain;
        }

        private static String requireCode(String code) {
            if (blank(code)) {
                throw new IllegalArgumentException("AI failure code must not be blank.");
            }
            return code;
        }
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
