package com.masterenglish.api.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ErrorCodeCompatibilityTests {

    @Test
    void existingCodesKeepStatusAndName() {
        Map<String, HttpStatus> expected =
                Map.ofEntries(
                        Map.entry("VALIDATION_ERROR", HttpStatus.BAD_REQUEST),
                        Map.entry("UNAUTHENTICATED", HttpStatus.UNAUTHORIZED),
                        Map.entry("ACCESS_DENIED", HttpStatus.FORBIDDEN),
                        Map.entry("RESOURCE_NOT_FOUND", HttpStatus.NOT_FOUND),
                        Map.entry("CONFLICT", HttpStatus.CONFLICT),
                        Map.entry("PAYLOAD_TOO_LARGE", HttpStatus.CONTENT_TOO_LARGE),
                        Map.entry("RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS),
                        Map.entry("OTP_INVALID", HttpStatus.BAD_REQUEST),
                        Map.entry("OTP_EXPIRED", HttpStatus.BAD_REQUEST),
                        Map.entry("REGISTRATION_EXPIRED", HttpStatus.BAD_REQUEST),
                        Map.entry("PASSWORD_REJECTED", HttpStatus.BAD_REQUEST),
                        Map.entry("RESET_TOKEN_INVALID", HttpStatus.BAD_REQUEST),
                        Map.entry("SERVICE_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE),
                        Map.entry("INTERNAL_ERROR", HttpStatus.INTERNAL_SERVER_ERROR),
                        Map.entry("NO_ELIGIBLE_QUESTIONS", HttpStatus.CONFLICT),
                        Map.entry("INSUFFICIENT_QUESTIONS", HttpStatus.CONFLICT));
        for (var entry : expected.entrySet()) {
            ErrorCode code = ErrorCode.valueOf(entry.getKey());
            assertThat(code.getHttpStatus()).isEqualTo(entry.getValue());
        }
    }
}
