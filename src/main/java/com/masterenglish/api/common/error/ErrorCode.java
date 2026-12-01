package com.masterenglish.api.common.error;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;

public enum ErrorCode {
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED),
    ACCESS_DENIED(HttpStatus.FORBIDDEN),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND),
    CONFLICT(HttpStatus.CONFLICT),
    PAYLOAD_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS),
    OTP_INVALID(HttpStatus.BAD_REQUEST),
    OTP_EXPIRED(HttpStatus.BAD_REQUEST),
    REGISTRATION_EXPIRED(HttpStatus.BAD_REQUEST),
    PASSWORD_REJECTED(HttpStatus.BAD_REQUEST),
    RESET_TOKEN_INVALID(HttpStatus.BAD_REQUEST),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR),
    DECK_NOT_STUDIED(HttpStatus.CONFLICT),
    NO_ELIGIBLE_QUESTIONS(
            HttpStatus.CONFLICT,
            DetailKey.count("requestedCount"),
            DetailKey.count("availableCount")),
    INSUFFICIENT_QUESTIONS(
            HttpStatus.CONFLICT,
            DetailKey.count("requestedCount"),
            DetailKey.count("availableCount")),
    AI_DISABLED(HttpStatus.SERVICE_UNAVAILABLE),
    AI_QUOTA_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS),
    AI_CONTEXT_UNAVAILABLE(HttpStatus.CONFLICT),
    AI_CONTENT_NOT_ALLOWED(HttpStatus.FORBIDDEN),
    AI_PROVIDER_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE),
    AI_PROVIDER_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT),
    AI_INVALID_OUTPUT(HttpStatus.BAD_GATEWAY),
    IDEMPOTENCY_CONFLICT(HttpStatus.CONFLICT),
    OPEN_ATTEMPT_LIMIT_REACHED(
            HttpStatus.CONFLICT,
            DetailKey.count("openAttemptCount"),
            DetailKey.count("maxOpenAttempts"),
            DetailKey.uuidList("activeAttemptIds")),
    VERSION_CONFLICT(
            HttpStatus.CONFLICT,
            DetailKey.count("currentVersion"),
            DetailKey.uuidOrNull("currentSelectedOptionId")),
    ATTEMPT_NOT_OPEN(HttpStatus.CONFLICT, DetailKey.enumValue("attemptStatus")),
    OPTION_NOT_IN_SNAPSHOT(HttpStatus.BAD_REQUEST),
    ATTEMPT_NOT_SUBMITTED(HttpStatus.CONFLICT, DetailKey.enumValue("attemptStatus")),
    MISTAKE_SOURCE_UNAVAILABLE(
            HttpStatus.CONFLICT,
            DetailKey.count("requestedCount"),
            DetailKey.count("availableCount"),
            DetailKey.uuidList("unavailableMistakeIds")),
    MISTAKE_EXPANSION_LIMIT_EXCEEDED(
            HttpStatus.CONFLICT,
            DetailKey.count("expandedQuestionCount"),
            DetailKey.count("maxQuestionCount"));

    private final HttpStatus httpStatus;
    private final Map<String, DetailType> detailTypes;

    ErrorCode(HttpStatus httpStatus, DetailKey... detailKeys) {
        this.httpStatus = httpStatus;
        Map<String, DetailType> types = new LinkedHashMap<>();
        for (DetailKey key : detailKeys) {
            types.put(key.name(), key.type());
        }
        this.detailTypes = Collections.unmodifiableMap(types);
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }

    /** Fixed allowlist in code. A key not listed here must never be sent to the client. */
    public boolean allowsDetail(String key) {
        return key != null && detailTypes.containsKey(key);
    }

    public DetailType detailType(String key) {
        DetailType type = key == null ? null : detailTypes.get(key);
        if (type == null) {
            throw new IllegalArgumentException(
                    "Detail key '" + key + "' is not allowlisted for " + this);
        }
        return type;
    }
}
