package com.masterenglish.api.modules.results.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;

/** Canonical SHA-256 request hash for POST /api/v1/attempts idempotency (brief T3 §3.M4). */
final class RequestHasher {

    private static final ObjectMapper CANONICAL_MAPPER =
            new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private RequestHasher() {}

    static String hash(StartAttemptRequest request) {
        String mode =
                request.mode() == null || request.mode().isBlank() ? "PRACTICE" : request.mode();
        SourceRequest src = request.source();

        Map<String, Object> sourceMap = new TreeMap<>();
        sourceMap.put("type", src.type());
        switch (src.type()) {
            case "MISTAKES" ->
                    sourceMap.put(
                            "mistakeIds",
                            src.mistakeIds().stream()
                                    .map(RequestHasher::uuidLower)
                                    .sorted()
                                    .toList());
            case "PRACTICE_SET" -> {
                sourceMap.put("practiceSetId", uuidLower(src.practiceSetId()));
                if (src.partNumbers() != null && !src.partNumbers().isEmpty()) {
                    sourceMap.put(
                            "partNumbers",
                            src.partNumbers().stream().filter(Objects::nonNull).sorted().toList());
                }
            }
            case "GRAMMAR_TOPIC" -> sourceMap.put("topicId", uuidLower(src.topicId()));
            case "MIXED_GRAMMAR" -> {
                List<String> sortedTopics =
                        src.topicIds().stream().map(RequestHasher::uuidLower).sorted().toList();
                sourceMap.put("topicIds", sortedTopics);
            }
            default -> throw new IllegalArgumentException("Unsupported source type: " + src.type());
        }

        Map<String, Object> root = new TreeMap<>();
        root.put("mode", mode);
        root.put("source", sourceMap);
        if (request.questionCount() != null) {
            root.put("questionCount", request.questionCount());
        }
        if (request.timeLimitSeconds() != null) {
            root.put("timeLimitSeconds", request.timeLimitSeconds());
        }

        try {
            return sha256Hex(CANONICAL_MAPPER.writeValueAsString(root));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to hash start attempt request", e);
        }
    }

    /**
     * True when a stored hash belongs to this request. Attempts stored by the V13 engine kept their
     * own hash form, so the same Idempotency-Key must still replay them.
     */
    static boolean matches(String stored, StartAttemptRequest request) {
        return stored.equals(hash(request)) || stored.equals(legacyHash(request));
    }

    /**
     * The V13 form: {@code GRAMMAR_TOPIC|topic|count} or {@code MIXED_GRAMMAR|[sorted
     * topics]|count}, with the topics in natural UUID order. Null for any other request.
     */
    static String legacyHash(StartAttemptRequest request) {
        SourceRequest src = request.source();
        Integer count = request.questionCount();
        if (count == null) {
            return null;
        }
        if ("GRAMMAR_TOPIC".equals(src.type())) {
            return sha256Hex("GRAMMAR_TOPIC|" + src.topicId() + "|" + count);
        }
        if ("MIXED_GRAMMAR".equals(src.type())) {
            List<UUID> topics = src.topicIds().stream().sorted().toList();
            return sha256Hex("MIXED_GRAMMAR|" + topics + "|" + count);
        }
        return null;
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available.", e);
        }
    }

    private static String uuidLower(UUID id) {
        return id.toString().toLowerCase(Locale.ROOT);
    }
}
