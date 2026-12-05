package com.masterenglish.api.common.api;

import java.util.Locale;

/** Shared helpers for building escaped SQL LIKE / ILIKE patterns using {@code ESCAPE '\'}. */
public final class SearchPatterns {

    private SearchPatterns() {}

    public static String escapeLike(String raw) {
        if (raw == null) {
            return null;
        }
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    public static String containsPattern(String raw) {
        String trimmed = raw == null ? null : raw.strip();
        if (trimmed == null || trimmed.isEmpty()) {
            return null;
        }
        return "%" + escapeLike(trimmed) + "%";
    }

    public static String lowerContainsPattern(String raw) {
        String trimmed = raw == null ? null : raw.strip();
        if (trimmed == null || trimmed.isEmpty()) {
            return null;
        }
        return "%" + escapeLike(trimmed.toLowerCase(Locale.ROOT)) + "%";
    }

    public static String lowerPrefixPattern(String raw) {
        String trimmed = raw == null ? null : raw.strip();
        if (trimmed == null || trimmed.isEmpty()) {
            return null;
        }
        return escapeLike(trimmed.toLowerCase(Locale.ROOT)) + "%";
    }
}
