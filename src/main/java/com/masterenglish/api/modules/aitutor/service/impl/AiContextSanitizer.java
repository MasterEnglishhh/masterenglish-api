package com.masterenglish.api.modules.aitutor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.masterenglish.api.common.ai.AiGeneration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Minimizes an authorized snapshot projection for this request only. */
final class AiContextSanitizer {
    private static final Pattern EMAIL =
            Pattern.compile(
                    "(?iu)(?<![\\p{L}\\p{N}.!#$%&'*+/=?^_{}|~-])"
                            + "[\\p{L}\\p{N}.!#$%&'*+/=?^_{}|~-]{1,64}"
                            + "@[\\p{L}\\p{N}-]{1,63}(?:\\.[\\p{L}\\p{N}-]{1,63})+");
    private static final Pattern UNALIASED_ADDRESS =
            Pattern.compile("[\\p{L}\\p{N}]@[\\p{L}\\p{N}]");
    private static final Pattern ALIAS = Pattern.compile("(?i)\\[email-\\d+]");
    private static final Pattern UUID =
            Pattern.compile("(?i)\\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\b");
    private static final Pattern SECRET =
            Pattern.compile(
                    "(?i)(?:bearer\\s+|sk-[a-z0-9_-]{16,}|(?:AKIA|ASIA)[A-Z0-9]{16}"
                            + "|(?:api[_ -]?key|access[_ -]?token|authorization|(?:set-)?cookie"
                            + "|password|passwd|client[_ -]?secret)\\s*[:=]"
                            + "|eyJ[a-z0-9_-]{10,}\\.|-----BEGIN [A-Z ]*PRIVATE KEY-----"
                            + "|\\b(?:[a-z][a-z0-9+.-]*://|www\\.)|[?&](?:x-amz-[^=\\s]+|signature|sig)=)");
    private static final Pattern PHONE =
            Pattern.compile(
                    "(?<![\\p{L}\\d])(?:\\+\\d(?:[ ().-]*\\d){7,14}|"
                            + "(?:\\(\\d{3}\\)|\\d{3})[ .-]+\\d{3}[ .-]+\\d{4}|\\d{10,15})(?!\\d)");
    private static final Pattern ADDRESS_DETAIL =
            Pattern.compile(
                    "(?i)\\b(?:e-?mail(?:ing)? address|e-?mail domain|local part|at sign|spell|"
                            + "phone number|area code)\\b|địa chỉ (?:e-?mail|thư điện tử)|số điện thoại");
    private static final Set<String> PRIVATE_FIELDS =
            Set.of(
                    "url",
                    "mediaurl",
                    "storageurl",
                    "signedurl",
                    "playbackurl",
                    "bucket",
                    "key",
                    "storagekey",
                    "objectkey",
                    "storagepath",
                    "session",
                    "sessiondata",
                    "token",
                    "accesstoken",
                    "refreshtoken",
                    "credential",
                    "credentials",
                    "password",
                    "cookie",
                    "authorization",
                    "apikey",
                    "secretaccesskey",
                    "clientsecret");

    private final Map<String, String> aliases = new LinkedHashMap<>();

    private AiContextSanitizer() {}

    static JsonNode sanitize(JsonNode source) {
        var sanitizer = new AiContextSanitizer();
        JsonNode result = sanitizer.copy(source, false);
        if (!sanitizer.aliases.isEmpty()) {
            if (ADDRESS_DETAIL.matcher(source.path("prompt").asText()).find()
                    || ADDRESS_DETAIL.matcher(source.path("insertSentence").asText()).find()) {
                throw unavailable();
            }
            checkOptions(source.path("options"), result.path("options"));
        }
        return result;
    }

    private JsonNode copy(JsonNode node, boolean fixedReference) {
        if (node.isObject()) {
            var output = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            node.fields()
                    .forEachRemaining(
                            field -> {
                                String name = field.getKey();
                                String normalized =
                                        name.replaceAll("[^a-zA-Z0-9]", "")
                                                .toLowerCase(Locale.ROOT);
                                if (normalized.endsWith("id")
                                        || normalized.contains("uuid")
                                        || normalized.contains("attempt")
                                        || normalized.contains("snapshot")
                                        || normalized.contains("revision")
                                        || PRIVATE_FIELDS.contains(normalized)) {
                                    throw new AiGeneration.Failure(
                                            "AI_CONTEXT_UNAVAILABLE",
                                            false,
                                            "Trusted context contains a private identifier field.");
                                }
                                rejectSensitive(name);
                                if (EMAIL.matcher(name).find()) {
                                    throw unavailable();
                                }
                                output.set(
                                        name,
                                        copy(
                                                field.getValue(),
                                                "materialKey".equals(name)
                                                        || "anchor".equals(name)));
                            });
            return output;
        }
        if (node.isArray()) {
            var output = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            node.forEach(value -> output.add(copy(value, fixedReference)));
            return output;
        }
        return node.isTextual()
                ? TextNode.valueOf(sanitizeText(node.textValue(), fixedReference))
                : node;
    }

    private String sanitizeText(String value, boolean fixedReference) {
        rejectSensitive(value);
        Matcher emails = EMAIL.matcher(value);
        if (!emails.find()) {
            if (UNALIASED_ADDRESS.matcher(value).find()) {
                throw unavailable();
            }
            return value;
        }
        if (fixedReference) {
            throw unavailable();
        }
        String sanitized =
                emails.reset()
                        .replaceAll(
                                match -> {
                                    String email = match.group();
                                    int at = email.lastIndexOf('@');
                                    String normalized =
                                            email.substring(0, at + 1)
                                                    + email.substring(at + 1)
                                                            .toLowerCase(Locale.ROOT);
                                    return aliases.computeIfAbsent(
                                            normalized,
                                            ignored -> "[email-" + (aliases.size() + 1) + "]");
                                });
        if (UNALIASED_ADDRESS.matcher(sanitized).find()) {
            throw unavailable();
        }
        return sanitized;
    }

    private static void rejectSensitive(String value) {
        if (UUID.matcher(value).find()
                || SECRET.matcher(value).find()
                || PHONE.matcher(value).find()
                || ALIAS.matcher(value).find()) {
            throw unavailable();
        }
    }

    static boolean containsSensitiveOutput(String text) {
        return UUID.matcher(text).find()
                || SECRET.matcher(text).find()
                || PHONE.matcher(text).find()
                || EMAIL.matcher(text).find()
                || UNALIASED_ADDRESS.matcher(text).find();
    }

    private static void checkOptions(JsonNode original, JsonNode sanitized) {
        Map<String, String> originalsByAlias = new HashMap<>();
        for (int i = 0; i < original.size(); i++) {
            String raw = original.path(i).path("body").asText().strip();
            String alias = sanitized.path(i).path("body").asText().strip();
            String prior = originalsByAlias.putIfAbsent(alias, raw);
            if (prior != null && !prior.equals(raw)) {
                throw unavailable();
            }
        }
    }

    private static AiGeneration.Failure unavailable() {
        return new AiGeneration.Failure(
                "AI_CONTEXT_UNAVAILABLE",
                false,
                "Trusted context contains text that cannot be sent to an AI provider.");
    }
}
