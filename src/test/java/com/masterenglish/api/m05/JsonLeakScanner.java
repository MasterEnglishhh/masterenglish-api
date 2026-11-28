package com.masterenglish.api.m05;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Recursive pre-submit leak scanner (T7 §3.M2): checks forbidden keys (exact case-insensitive
 * match), forbidden material values, and forbidden private strings extracted from DB snapshots.
 */
final class JsonLeakScanner {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final Set<String> FORBIDDEN_KEYS_LOWER =
            Set.of(
                    "private_snapshot",
                    "privatesnapshot",
                    "answer_key_snapshot",
                    "answerkeysnapshot",
                    "correctoption",
                    "correctoptionid",
                    "correctoptionlabel",
                    "correct_option_snapshot_id",
                    "correct_option_ordinal",
                    "iscorrect",
                    "is_correct",
                    "explanation",
                    "evidence",
                    "transcript",
                    "optiontranscripts",
                    "option_transcripts",
                    "prompttranscript",
                    "prompt_transcript",
                    "reviewmaterials",
                    "review",
                    "answer",
                    "meta",
                    "sourceoptionid",
                    "source_option_id",
                    "score");

    private JsonLeakScanner() {}

    static List<String> scan(String rawJson, Collection<String> forbiddenTexts) {
        List<String> violations = new ArrayList<>();
        try {
            JsonNode tree = MAPPER.readTree(rawJson);
            scanNode("$", tree, violations);
        } catch (Exception ex) {
            violations.add("Invalid JSON response: " + ex.getMessage());
        }
        for (String text : forbiddenTexts) {
            if (text != null && !text.isBlank() && rawJson.contains(text)) {
                violations.add("Forbidden private text substring found: " + text);
            }
        }
        return violations;
    }

    static Set<String> extractPrivateStrings(
            List<String> privateSnapshotJsons, List<String> answerKeySnapshotJsons) {
        Set<String> out = new LinkedHashSet<>();
        for (String json : privateSnapshotJsons) {
            if (json == null || json.isBlank()) {
                continue;
            }
            try {
                JsonNode root = MAPPER.readTree(json);
                for (JsonNode mat : root.path("materials")) {
                    for (JsonNode seg : mat.path("body").path("segments")) {
                        String t = seg.path("text").asText(null);
                        if (t != null && !t.isBlank()) {
                            out.add(t);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        for (String json : answerKeySnapshotJsons) {
            if (json == null || json.isBlank()) {
                continue;
            }
            try {
                JsonNode root = MAPPER.readTree(json);
                String exp = root.path("explanation").asText(null);
                if (exp != null && !exp.isBlank()) {
                    out.add(exp);
                }
                JsonNode pt = root.path("prompt_transcript");
                if (pt.isObject()) {
                    String txt = pt.path("text").asText(null);
                    if (txt != null && !txt.isBlank()) {
                        out.add(txt);
                    }
                }
                for (JsonNode ot : root.path("option_transcripts")) {
                    String txt = ot.path("text").asText(null);
                    if (txt != null && !txt.isBlank()) {
                        out.add(txt);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static void scanNode(String path, JsonNode node, List<String> violations) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                String key = entry.getKey();
                JsonNode val = entry.getValue();
                String childPath = path + "." + key;
                if (FORBIDDEN_KEYS_LOWER.contains(key.toLowerCase(Locale.ROOT))) {
                    violations.add("Forbidden key at " + childPath);
                }
                if (("materialType".equalsIgnoreCase(key) || "material_type".equalsIgnoreCase(key))
                        && val.isTextual()
                        && "TRANSCRIPT".equalsIgnoreCase(val.asText())) {
                    violations.add("Forbidden TRANSCRIPT materialType at " + childPath);
                }
                if ("visibility".equalsIgnoreCase(key)
                        && val.isTextual()
                        && "AFTER_SUBMIT".equalsIgnoreCase(val.asText())) {
                    violations.add("Forbidden AFTER_SUBMIT visibility at " + childPath);
                }
                scanNode(childPath, val, violations);
            }
        } else if (node.isArray()) {
            for (int i = 0; i < node.size(); i++) {
                scanNode(path + "[" + i + "]", node.get(i), violations);
            }
        }
    }
}
