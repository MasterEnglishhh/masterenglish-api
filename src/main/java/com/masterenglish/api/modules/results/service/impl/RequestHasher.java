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
            case "PRACTICE_SET" -> sourceMap.put("practiceSetId", uuidLower(src.practiceSetId()));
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

        try {
            String canonical = CANONICAL_MAPPER.writeValueAsString(root);
            byte[] digest =
                    MessageDigest.getInstance("SHA-256")
                            .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Failed to hash start attempt request", e);
        }
    }

    private static String uuidLower(UUID id) {
        return id.toString().toLowerCase(Locale.ROOT);
    }
}
