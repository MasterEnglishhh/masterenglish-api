package com.masterenglish.api.modules.practice.service.impl;

import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.DIFFICULTIES;
import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.fail;
import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.rejectUnknown;
import static com.masterenglish.api.modules.practice.service.impl.SnapshotJsonSupport.uuid;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns authoring materials (M08 shape: document_key, usage_role, TEXT body as a string) into the
 * M05 shape that {@link SnapshotJsonSupport#parseAndValidateMaterials} and the projections read.
 * Elements already in M05 shape (material_key present) pass through unchanged.
 */
final class AuthoringContentAdapter {

    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;
    private static final Set<String> AUTHORING_FIELDS =
            Set.of(
                    "id",
                    "position",
                    "document_key",
                    "material_type",
                    "usage_role",
                    "media_id",
                    "body");
    private static final Set<String> AUTHORING_TYPES =
            Set.of("TEXT", "IMAGE", "AUDIO", "TRANSCRIPT");
    private static final Set<String> AUTHORING_ROLES =
            Set.of("STIMULUS", "TRANSCRIPT", "EXPLANATION");
    private static final Pattern BLANK = Pattern.compile("\\{\\{blank:([^}]+)\\}\\}");

    private AuthoringContentAdapter() {}

    /** True when any material is in authoring shape, so the children rules apply. */
    static boolean hasAuthoringMaterial(JsonNode materials) {
        if (materials == null || !materials.isArray()) {
            return false;
        }
        for (JsonNode material : materials) {
            if (material.isObject() && !material.hasNonNull("material_key")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the materials in M05 shape. A non-array node is returned unchanged so the M05 parser
     * rejects it with its own message.
     */
    static JsonNode materials(
            JsonNode materials, Function<Set<UUID>, Map<UUID, MediaDescriptor>> describeMedia) {
        if (materials == null || !materials.isArray()) {
            return materials;
        }
        ArrayNode out = NODES.arrayNode();
        for (JsonNode material : materials) {
            out.add(
                    material.isObject() && !material.hasNonNull("material_key")
                            ? convert(material, describeMedia)
                            : material);
        }
        return out;
    }

    private static ObjectNode convert(
            JsonNode material, Function<Set<UUID>, Map<UUID, MediaDescriptor>> describeMedia) {
        rejectUnknown(material, AUTHORING_FIELDS, "material field");
        String type = material.path("material_type").asText("");
        if (!AUTHORING_TYPES.contains(type)) {
            throw fail("material_type chỉ nhận TEXT, IMAGE, AUDIO hoặc TRANSCRIPT.");
        }
        String role =
                material.hasNonNull("usage_role")
                        ? material.path("usage_role").asText("")
                        : "STIMULUS";
        if (!AUTHORING_ROLES.contains(role)) {
            throw fail("usage_role chỉ nhận STIMULUS, TRANSCRIPT hoặc EXPLANATION.");
        }
        if ("TEXT".equals(type) && "TRANSCRIPT".equals(role)) {
            throw fail("Học liệu TRANSCRIPT phải dùng material_type TRANSCRIPT với body.segments.");
        }
        int position = material.path("position").asInt(0);
        ObjectNode out = NODES.objectNode();
        out.put(
                "material_key",
                material.hasNonNull("document_key")
                        ? material.path("document_key").asText()
                        : "m" + position);
        out.put("material_type", "TEXT".equals(type) ? "RICH_TEXT" : type);
        out.put("visibility", "STIMULUS".equals(role) ? "BEFORE_SUBMIT" : "AFTER_SUBMIT");
        out.put("position", position);
        if (material.hasNonNull("media_id")) {
            out.set("media_asset_id", material.get("media_id"));
        }
        out.set("body", body(material, type, role, describeMedia));
        return out;
    }

    private static JsonNode body(
            JsonNode material,
            String type,
            String role,
            Function<Set<UUID>, Map<UUID, MediaDescriptor>> describeMedia) {
        JsonNode raw = material.get("body");
        if ("TEXT".equals(type)) {
            if (raw == null || !raw.isTextual()) {
                throw fail("material TEXT phải có body là chuỗi.");
            }
            return richText(raw.asText(), role);
        }
        if (raw != null && !raw.isNull() && !raw.isObject()) {
            throw fail("material " + type + " có body phải là object.");
        }
        ObjectNode body =
                raw != null && raw.isObject() ? ((ObjectNode) raw).deepCopy() : NODES.objectNode();
        if ("AUDIO".equals(type)
                && !body.has("duration_seconds")
                && material.hasNonNull("media_id")) {
            UUID mediaId = uuid(material.get("media_id"), "media_id phải là UUID.");
            MediaDescriptor media = describeMedia.apply(Set.of(mediaId)).get(mediaId);
            if (media != null && media.durationMs() != null) {
                body.put("duration_seconds", (media.durationMs() + 999) / 1000);
            }
        }
        return body;
    }

    /**
     * Blank line starts a paragraph, a single line break becomes a break, {{blank:key}} a blank.
     */
    private static ObjectNode richText(String raw, String role) {
        ObjectNode body = NODES.objectNode();
        body.put("document_kind", "EXPLANATION".equals(role) ? "EXPLANATION" : "OTHER");
        ArrayNode blocks = body.putArray("blocks");
        for (String paragraph : raw.replace("\r\n", "\n").split("\n\\s*\n")) {
            if (paragraph.isBlank()) {
                continue;
            }
            ArrayNode inlines = NODES.arrayNode();
            String[] lines = paragraph.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) {
                    inlines.add(NODES.objectNode().put("type", "break"));
                }
                addLine(inlines, lines[i]);
            }
            ObjectNode block = NODES.objectNode();
            block.put("type", "paragraph");
            block.set("inlines", inlines);
            blocks.add(block);
        }
        return body;
    }

    private static void addLine(ArrayNode inlines, String line) {
        Matcher matcher = BLANK.matcher(line);
        int last = 0;
        while (matcher.find()) {
            addText(inlines, line.substring(last, matcher.start()));
            inlines.add(
                    NODES.objectNode()
                            .put("type", "blank")
                            .put("blank_key", matcher.group(1).trim()));
            last = matcher.end();
        }
        addText(inlines, line.substring(last));
    }

    private static void addText(ArrayNode inlines, String text) {
        if (!text.isEmpty()) {
            inlines.add(NODES.objectNode().put("type", "text").put("text", text));
        }
    }

    /**
     * A practice set's selection config in the shape the selection runs with, with its deck and
     * topic.
     */
    record DynamicConfig(ObjectNode config, UUID deckId, UUID topicId) {}

    private static final Set<String> DYNAMIC_FIELDS =
            Set.of(
                    "version",
                    "deck_id",
                    "mode",
                    "topic_ids",
                    "part_number",
                    "difficulty",
                    "question_count");
    private static final Set<String> VOCABULARY_MODES =
            Set.of("FLASHCARD", "MULTIPLE_CHOICE", "MIXED");

    /**
     * Reads a DYNAMIC set's selection config. Authoring configs (with version) become the shape the
     * selection runs with: questionCount, partNumbers, grammarTopicIds, and the deck in its own
     * field. Other configs pass through unchanged.
     */
    static DynamicConfig dynamicConfig(String category, JsonNode setData) {
        UUID setDeck = optionalUuid(setData.get("deck_id"), "deck_id phải là UUID.");
        UUID setTopic = optionalUuid(setData.get("topic_id"), "topic_id phải là UUID.");
        JsonNode raw = setData.get("selection_config");
        if (raw == null || !raw.isObject() || !raw.hasNonNull("version")) {
            ObjectNode passThrough =
                    raw != null && raw.isObject() ? ((ObjectNode) raw).deepCopy() : null;
            return new DynamicConfig(passThrough, setDeck, setTopic);
        }
        return authoringDynamicConfig(category, setData, (ObjectNode) raw, setDeck, setTopic);
    }

    private static DynamicConfig authoringDynamicConfig(
            String category, JsonNode setData, ObjectNode raw, UUID setDeck, UUID setTopic) {
        rejectUnknown(raw, DYNAMIC_FIELDS, "selection_config field");
        if (!raw.path("version").isInt() || raw.path("version").asInt() != 1) {
            throw fail("selection_config version không được hỗ trợ cho category.");
        }
        JsonNode count = raw.path("question_count");
        if (!count.isInt() || count.asInt() < 1 || count.asInt() > 100) {
            throw fail("selection_config.question_count phải từ 1 đến 100.");
        }
        ObjectNode out = NODES.objectNode();
        out.put("questionCount", count.asInt());
        if (raw.hasNonNull("difficulty")) {
            String difficulty = raw.path("difficulty").asText();
            if (!raw.path("difficulty").isTextual() || !DIFFICULTIES.contains(difficulty)) {
                throw fail("selection_config.difficulty không hợp lệ.");
            }
            out.put("difficulty", difficulty);
        }
        UUID deck = setDeck;
        JsonNode setPart = setData.path("part_number");
        switch (category) {
            case "TOEIC" -> {
                if (!setPart.isInt() || raw.hasNonNull("deck_id") || raw.hasNonNull("topic_ids")) {
                    throw fail("TOEIC DYNAMIC yêu cầu Part trên set, không nhận deck/topics.");
                }
                if (raw.hasNonNull("mode")) {
                    throw fail("TOEIC DYNAMIC không nhận mode.");
                }
                if (raw.hasNonNull("part_number")
                        && (!raw.path("part_number").isInt()
                                || raw.path("part_number").asInt() != setPart.asInt())) {
                    throw fail("selection_config.part_number phải khớp part_number của set.");
                }
                out.putArray("partNumbers").add(setPart.asInt());
            }
            case "VOCABULARY" -> {
                if (raw.hasNonNull("topic_ids") || raw.hasNonNull("part_number")) {
                    throw fail("Vocabulary DYNAMIC không nhận topic/Part.");
                }
                if (raw.hasNonNull("mode")
                        && (!raw.path("mode").isTextual()
                                || !VOCABULARY_MODES.contains(raw.path("mode").asText()))) {
                    throw fail("selection_config.mode không hợp lệ.");
                }
                // shortcut: the selection ignores mode; persist it when a mode-aware renderer
                // exists
                UUID configDeck =
                        optionalUuid(raw.get("deck_id"), "selection_config.deck_id phải là UUID.");
                if (configDeck != null && setDeck != null && !configDeck.equals(setDeck)) {
                    throw fail("deck_id của bộ đề và selection_config phải khớp.");
                }
                deck = configDeck != null ? configDeck : setDeck;
            }
            case "GRAMMAR" -> {
                if (raw.hasNonNull("deck_id") || raw.hasNonNull("part_number")) {
                    throw fail("Grammar DYNAMIC không nhận deck/Part.");
                }
                if (raw.hasNonNull("mode")) {
                    throw fail("Grammar DYNAMIC không nhận mode.");
                }
                if (raw.hasNonNull("topic_ids")) {
                    out.set(
                            "grammarTopicIds",
                            uuidArray(raw.get("topic_ids"), "selection_config.topic_ids"));
                }
            }
            default -> throw fail("category không hỗ trợ cho DYNAMIC Practice Set.");
        }
        return new DynamicConfig(out, deck, setTopic);
    }

    private static UUID optionalUuid(JsonNode node, String message) {
        return node == null || node.isNull() ? null : uuid(node, message);
    }

    private static ArrayNode uuidArray(JsonNode values, String field) {
        if (!values.isArray() || values.isEmpty()) {
            throw fail(field + " phải là mảng UUID không rỗng.");
        }
        Set<UUID> seen = new HashSet<>();
        ArrayNode out = NODES.arrayNode();
        for (JsonNode value : values) {
            UUID id = uuid(value, field + " phải chứa UUID hợp lệ.");
            if (!seen.add(id)) {
                throw fail(field + " không được trùng UUID.");
            }
            out.add(id.toString());
        }
        return out;
    }
}
