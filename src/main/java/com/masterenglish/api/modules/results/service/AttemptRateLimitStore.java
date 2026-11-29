package com.masterenglish.api.modules.results.service;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Optional distributed counter store used by attempt rate limiting when Redis backend is active.
 */
public interface AttemptRateLimitStore {

    /**
     * Checks and records a single hit inside the sliding window.
     *
     * @return retry-after seconds (&gt; 0) if throttled, or {@code 0} when permitted.
     */
    long checkAndRecord(String scope, UUID userId, Instant now, Duration window, int limit);

    /**
     * Signals transient distributed rate-limiter backend failure so callers can fall back cleanly.
     */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
