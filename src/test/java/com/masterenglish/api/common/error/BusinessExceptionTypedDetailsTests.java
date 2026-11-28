package com.masterenglish.api.common.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BusinessExceptionTypedDetailsTests {

    private enum SampleStatus {
        SUBMITTED
    }

    @Test
    void countRejectsNegative() {
        var zero =
                new BusinessException(
                        ErrorCode.INSUFFICIENT_QUESTIONS,
                        "msg",
                        Map.of("requestedCount", 0, "availableCount", 5L));
        assertThat(zero.getDetails())
                .containsEntry("requestedCount", 0)
                .containsEntry("availableCount", 5L);

        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.INSUFFICIENT_QUESTIONS,
                                        "msg",
                                        Map.of("requestedCount", -1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.INSUFFICIENT_QUESTIONS,
                                        "msg",
                                        Map.of("requestedCount", -1L)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.INSUFFICIENT_QUESTIONS,
                                        "msg",
                                        Map.of("requestedCount", "1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void uuidOrNullAcceptsNull() {
        Map<String, Object> withNull = new HashMap<>();
        withNull.put("currentVersion", 2);
        withNull.put("currentSelectedOptionId", null);
        var exNull = new BusinessException(ErrorCode.VERSION_CONFLICT, "conflict", withNull);
        assertThat(exNull.getDetails())
                .containsEntry("currentVersion", 2)
                .containsKey("currentSelectedOptionId")
                .containsEntry("currentSelectedOptionId", null);

        UUID id = UUID.randomUUID();
        var exUuid =
                new BusinessException(
                        ErrorCode.VERSION_CONFLICT,
                        "conflict",
                        Map.of("currentVersion", 2, "currentSelectedOptionId", id));
        assertThat(exUuid.getDetails()).containsEntry("currentSelectedOptionId", id);

        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.VERSION_CONFLICT,
                                        "conflict",
                                        Map.of(
                                                "currentVersion",
                                                2,
                                                "currentSelectedOptionId",
                                                id.toString())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void enumAcceptsEnumAndPattern() {
        var fromEnum =
                new BusinessException(
                        ErrorCode.ATTEMPT_NOT_OPEN,
                        "closed",
                        Map.of("attemptStatus", SampleStatus.SUBMITTED));
        assertThat(fromEnum.getDetails()).containsEntry("attemptStatus", "SUBMITTED");

        var fromString =
                new BusinessException(
                        ErrorCode.ATTEMPT_NOT_OPEN, "closed", Map.of("attemptStatus", "ABANDONED"));
        assertThat(fromString.getDetails()).containsEntry("attemptStatus", "ABANDONED");

        var notSubmitted =
                new BusinessException(
                        ErrorCode.ATTEMPT_NOT_SUBMITTED,
                        "not submitted",
                        Map.of("attemptStatus", "IN_PROGRESS"));
        assertThat(ErrorCode.ATTEMPT_NOT_SUBMITTED.getHttpStatus().value()).isEqualTo(409);
        assertThat(notSubmitted.getDetails()).containsEntry("attemptStatus", "IN_PROGRESS");

        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.ATTEMPT_NOT_OPEN,
                                        "closed",
                                        Map.of("attemptStatus", "submitted")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.ATTEMPT_NOT_OPEN,
                                        "closed",
                                        Map.of("attemptStatus", "NOT VALID!")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void uuidListRejectsNullElementAndMoreThan10() {
        List<UUID> ten = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ten.add(UUID.randomUUID());
        }
        var ok =
                new BusinessException(
                        ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED,
                        "limit",
                        Map.of(
                                "openAttemptCount",
                                5,
                                "maxOpenAttempts",
                                5,
                                "activeAttemptIds",
                                ten));
        assertThat(ok.getDetails().get("activeAttemptIds")).isEqualTo(ten);

        List<UUID> withNull = new ArrayList<>();
        withNull.add(null);
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED,
                                        "limit",
                                        Map.of("activeAttemptIds", withNull)))
                .isInstanceOf(IllegalArgumentException.class);

        List<UUID> eleven = new ArrayList<>(ten);
        eleven.add(UUID.randomUUID());
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED,
                                        "limit",
                                        Map.of("activeAttemptIds", eleven)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED,
                                        "limit",
                                        Map.of("activeAttemptIds", List.of("not-a-uuid"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownKeyRejected() {
        assertThatThrownBy(
                        () ->
                                new BusinessException(
                                        ErrorCode.IDEMPOTENCY_CONFLICT,
                                        "conflict",
                                        Map.of("secret", 1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void legacyTwoArgConstructorHasNoDetails() {
        var ex = new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found.");
        assertThat(ex.getDetails()).isEmpty();
    }
}
