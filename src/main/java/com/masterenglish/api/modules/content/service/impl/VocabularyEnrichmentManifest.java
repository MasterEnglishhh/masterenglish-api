package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Đọc và kiểm tra cấu trúc gói manifest bổ sung từ vựng {@code masterenglish-vocab-enrich-v1}. */
final class VocabularyEnrichmentManifest {

    private static final int MAX_MANIFEST_BYTES = 10 * 1024 * 1024;
    private static final int MAX_ENTRIES = 2000;
    private static final Pattern VOICE_ID = Pattern.compile("[a-zA-Z0-9_-]{1,100}");
    private static final Pattern LOCALE = Pattern.compile("[a-z]{2}-[A-Z]{2}");
    private static final Pattern MP3_FILENAME = Pattern.compile("[a-zA-Z0-9._-]+\\.mp3");
    private static final Pattern SHA256_HEX = Pattern.compile("[0-9a-f]{64}");

    record DictionarySourceSpec(
            String title,
            String sourceType,
            String sourceUrl,
            String author,
            String licenseCode,
            String attribution,
            String permissionNote) {}

    record SenseSpec(Integer senseNo, String partOfSpeech, String meaningVi, String definitionEn) {}

    record EntrySpec(
            String externalKey,
            String lemma,
            String ipa,
            Path audioFile,
            Integer durationMs,
            String sha256,
            List<SenseSpec> senses) {}

    record Manifest(
            String namespace,
            String locale,
            String voiceId,
            String modelSha256,
            String sourceUrl,
            String licenseCode,
            String attribution,
            DictionarySourceSpec dictionarySource,
            List<EntrySpec> entries) {}

    private VocabularyEnrichmentManifest() {}

    static Manifest read(Path path, ObjectMapper mapper) throws IOException {
        Path manifest = path.toRealPath();
        if (Files.size(manifest) > MAX_MANIFEST_BYTES) {
            throw new IllegalArgumentException("Enrichment manifest exceeds 10 MiB limit.");
        }
        JsonNode root = mapper.readTree(Files.readString(manifest));
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Manifest must be a JSON object.");
        }
        if (root.path("schemaVersion").asInt(0) != 1
                || !"masterenglish-vocab-enrich-v1".equals(root.path("bundleType").asText())) {
            throw new IllegalArgumentException(
                    "Manifest requires schemaVersion=1 and"
                            + " bundleType=masterenglish-vocab-enrich-v1.");
        }
        String namespace = text(root, "namespace");
        String locale = text(root, "locale");
        String voiceId = text(root, "voiceId");
        if (namespace == null
                || locale == null
                || !LOCALE.matcher(locale).matches()
                || voiceId == null
                || !VOICE_ID.matcher(voiceId).matches()) {
            throw new IllegalArgumentException(
                    "Manifest has invalid namespace, locale or voiceId.");
        }

        DictionarySourceSpec dictSource = readDictionarySource(root.path("dictionarySource"));

        JsonNode entriesNode = root.path("entries");
        if (!entriesNode.isArray() || entriesNode.isEmpty() || entriesNode.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Manifest entries must contain 1..2000 items.");
        }

        Path baseDir = manifest.getParent();
        List<EntrySpec> entries = new ArrayList<>(entriesNode.size());
        for (JsonNode node : entriesNode) {
            entries.add(readEntry(baseDir, node));
        }

        return new Manifest(
                namespace,
                locale,
                voiceId,
                nonBlank(root, "modelSha256"),
                nonBlank(root, "sourceUrl"),
                nonBlank(root, "licenseCode"),
                nonBlank(root, "attribution"),
                dictSource,
                List.copyOf(entries));
    }

    private static DictionarySourceSpec readDictionarySource(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String title = nonBlank(node, "title");
        String sourceType = nonBlankOr(node, "sourceType", "SELF_AUTHORED");
        String licenseCode = text(node, "licenseCode");
        String permissionNote = text(node, "permissionNote");
        if ((licenseCode == null && permissionNote == null)) {
            throw new IllegalArgumentException(
                    "dictionarySource requires licenseCode or permissionNote.");
        }
        return new DictionarySourceSpec(
                title,
                sourceType,
                text(node, "sourceUrl"),
                text(node, "author"),
                licenseCode,
                text(node, "attribution"),
                permissionNote);
    }

    private static EntrySpec readEntry(Path baseDir, JsonNode node) throws IOException {
        String externalKey = nonBlank(node, "externalKey");
        String lemma = nonBlank(node, "lemma");
        String ipa = text(node, "ipa");

        String audioName = text(node, "audioFile");
        Path audioPath = null;
        Integer durationMs = null;
        String sha256 = null;
        if (audioName != null) {
            if (!MP3_FILENAME.matcher(audioName).matches()) {
                throw new IllegalArgumentException("Invalid MP3 filename: " + audioName);
            }
            Path candidate = baseDir.resolve(audioName).normalize();
            if (!candidate.startsWith(baseDir)) {
                throw new IllegalArgumentException(
                        "Audio file escapes manifest directory: " + audioName);
            }
            audioPath = candidate;
            durationMs = node.hasNonNull("durationMs") ? node.path("durationMs").asInt() : null;
            sha256 = text(node, "sha256");
            if (sha256 != null) {
                sha256 = sha256.toLowerCase(Locale.ROOT);
                if (!SHA256_HEX.matcher(sha256).matches()) {
                    throw new IllegalArgumentException("Invalid sha256 in entry: " + externalKey);
                }
            }
        }

        List<SenseSpec> senses = new ArrayList<>();
        if (node.path("senses").isArray()) {
            for (JsonNode s : node.path("senses")) {
                Integer senseNo = s.hasNonNull("senseNo") ? s.path("senseNo").asInt() : null;
                String pos = text(s, "partOfSpeech");
                String meaningVi = text(s, "meaningVi");
                String defEn = text(s, "definitionEn");
                senses.add(new SenseSpec(senseNo, pos, meaningVi, defEn));
            }
        }
        return new EntrySpec(
                externalKey, lemma, ipa, audioPath, durationMs, sha256, List.copyOf(senses));
    }

    private static String text(JsonNode node, String field) {
        JsonNode val = node.path(field);
        if (!val.isTextual()) {
            return null;
        }
        String trimmed = val.asText().strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String nonBlank(JsonNode node, String field) {
        String value = text(node, field);
        if (value == null) {
            throw new IllegalArgumentException("Missing required manifest field: " + field);
        }
        return value;
    }

    private static String nonBlankOr(JsonNode node, String field, String fallback) {
        String value = text(node, field);
        return value != null ? value : fallback;
    }
}
