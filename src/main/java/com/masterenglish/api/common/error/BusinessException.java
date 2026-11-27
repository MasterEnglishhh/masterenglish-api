package com.masterenglish.api.common.error;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The message must be safe to return to the client. Details are returned as extra ProblemDetail
 * members, and only keys allowlisted on the {@link ErrorCode} are accepted.
 */
public class BusinessException extends RuntimeException {

    private static final Pattern ENUM_PATTERN = Pattern.compile("^[A-Z][A-Z_]{0,31}$");
    private static final int MAX_UUID_LIST_SIZE = 10;

    private final ErrorCode errorCode;
    private final Map<String, Object> details;

    public BusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, Map.of());
    }

    /**
     * @throws IllegalArgumentException if a key is not allowlisted for the code, or a value does
     *     not match its {@link DetailType}. This is a programming error and is never sent to the
     *     client.
     */
    public BusinessException(ErrorCode errorCode, String message, Map<String, Object> details) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode);
        this.details = copyDetails(errorCode, Objects.requireNonNull(details));
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    private static Map<String, Object> copyDetails(ErrorCode code, Map<String, Object> details) {
        Map<String, Object> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : details.entrySet()) {
            String key = entry.getKey();
            DetailType type = code.detailType(key);
            copy.put(key, normalizeValue(key, type, entry.getValue()));
        }
        return Collections.unmodifiableMap(copy);
    }

    private static Object normalizeValue(String key, DetailType type, Object value) {
        return switch (type) {
            case COUNT -> {
                if ((value instanceof Integer i && i >= 0) || (value instanceof Long l && l >= 0)) {
                    yield value;
                }
                throw new IllegalArgumentException(
                        "Detail '" + key + "' must be a non-negative count.");
            }
            case UUID_OR_NULL -> {
                if (value == null || value instanceof UUID) {
                    yield value;
                }
                throw new IllegalArgumentException("Detail '" + key + "' must be a UUID or null.");
            }
            case ENUM -> {
                if (value instanceof Enum<?> enumValue) {
                    yield enumValue.name();
                }
                if (value instanceof String str && ENUM_PATTERN.matcher(str).matches()) {
                    yield str;
                }
                throw new IllegalArgumentException(
                        "Detail '" + key + "' must be an Enum or uppercase code string.");
            }
            case UUID_LIST -> {
                if (!(value instanceof List<?> rawList) || rawList.size() > MAX_UUID_LIST_SIZE) {
                    throw new IllegalArgumentException(
                            "Detail '" + key + "' must be a list of at most 10 UUIDs.");
                }
                List<UUID> uuids = new ArrayList<>(rawList.size());
                for (Object item : rawList) {
                    if (!(item instanceof UUID uuid)) {
                        throw new IllegalArgumentException(
                                "Detail '" + key + "' must contain non-null UUIDs only.");
                    }
                    uuids.add(uuid);
                }
                yield List.copyOf(uuids);
            }
        };
    }
}
