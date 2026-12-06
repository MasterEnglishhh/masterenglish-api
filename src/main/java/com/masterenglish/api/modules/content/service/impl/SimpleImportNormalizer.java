package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Đổi mục nhập dạng rút gọn (có {@code correct}) sang snapshot đầy đủ: sinh id lựa chọn, đáp án,
 * mặc định và học liệu dạng material_key. Mục dạng đầy đủ được giữ nguyên.
 */
public final class SimpleImportNormalizer {

    /** Media đã tải lên, tìm theo tên file. */
    public record MediaRef(UUID id, String mediaType, Integer durationMs) {}

    private static final Pattern BLANK = Pattern.compile("\\{\\{blank:([A-Za-z0-9_-]+)\\}\\}");

    private final Function<String, List<MediaRef>> media;
    private final List<QuestionBankJsonParser.FieldError> errors;

    private SimpleImportNormalizer(
            Function<String, List<MediaRef>> media,
            List<QuestionBankJsonParser.FieldError> errors) {
        this.media = media;
        this.errors = errors;
    }

    static boolean isSimple(JsonNode item) {
        if (item.has("correct")) {
            return true;
        }
        for (JsonNode child : item.path("children")) {
            if (child.has("correct")) {
                return true;
            }
        }
        return false;
    }

    static ObjectNode normalize(
            ObjectNode item,
            String defaultSourceId,
            Function<String, List<MediaRef>> media,
            List<QuestionBankJsonParser.FieldError> errors) {
        ObjectNode data = item.deepCopy();
        SimpleImportNormalizer normalizer = new SimpleImportNormalizer(media, errors);
        move(data, "part", "part_number");
        if (!data.has("category") && data.has("part_number")) {
            data.put("category", "TOEIC");
        }
        if (!data.has("source_id") && defaultSourceId != null) {
            data.put("source_id", defaultSourceId);
        }
        if (data.has("children")) {
            normalizer.group(data);
        } else {
            normalizer.question(data, data.path("external_key").asText());
            normalizer.questionMaterials(data);
        }
        return data;
    }

    private void question(ObjectNode data, String label) {
        putIfMissing(data, "question_type_code", "SINGLE_CHOICE");
        putIfMissing(data, "practice_mode", "STANDARD");
        putIfMissing(data, "difficulty", "MEDIUM");
        putIfMissing(data, "question_kind", "STANDARD");
        putIfMissing(data, "option_order", "FIXED");
        if (data.has("question")) {
            data.set("prompt_transcript", data.remove("question"));
        }
        for (String list : List.of("materials", "topic_ids", "word_sense_ids")) {
            if (!data.has(list)) {
                data.putArray(list);
            }
        }

        JsonNode speaker = data.remove("speaker");
        ArrayNode options = data.arrayNode();
        int position = 0;
        for (JsonNode raw : data.path("options")) {
            position++;
            ObjectNode option = options.addObject();
            option.put("id", UUID.randomUUID().toString());
            option.put("position", position);
            option.put("body", raw.isTextual() ? raw.asText() : raw.path("text").asText());
            JsonNode optionSpeaker = raw.hasNonNull("speaker") ? raw.get("speaker") : speaker;
            if (optionSpeaker != null) {
                option.set("speaker", optionSpeaker);
            }
        }
        data.set("options", options);

        String correct = data.path("correct").asText("").strip().toUpperCase();
        data.remove("correct");
        int index = correct.length() == 1 ? correct.charAt(0) - 'A' : -1;
        if (index < 0 || index >= options.size()) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "answer_key",
                            label + ": correct phải là chữ cái của một lựa chọn (A, B, C...)."));
        } else {
            data.putObject("answer_key")
                    .put("correctOptionId", options.get(index).path("id").asText());
        }
        // Báo ngay ở bước xem trước: máy chủ chặn xuất bản câu thiếu giải thích.
        if (data.path("explanation").asText("").isBlank()) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "explanation",
                            label + ": explanation (giải thích đáp án) là bắt buộc."));
        }
    }

    private void questionMaterials(ObjectNode data) {
        if (!data.has("audio") && !data.has("image")) {
            return;
        }
        ArrayNode materials = data.putArray("materials");
        image(data, materials, "photo");
        audio(data, materials);
    }

    private void group(ObjectNode data) {
        String key = data.path("external_key").asText();
        int part = data.path("part_number").asInt();
        String groupType =
                switch (part) {
                    case 3 -> "CONVERSATION";
                    case 4 -> "TALK";
                    case 6 -> "TEXT_COMPLETION";
                    default -> "PASSAGE";
                };
        putIfMissing(data, "group_type", groupType);
        putIfMissing(data, "title", key);

        ArrayNode materials = data.arrayNode();
        audio(data, materials);
        boolean graphic = image(data, materials, "graphic");
        if (data.has("table")) {
            material(materials, "graphic", "TABLE", "BEFORE_SUBMIT")
                    .set("body", data.remove("table"));
            graphic = true;
        }
        boolean transcript = data.has("transcript");
        if (transcript) {
            ArrayNode segments =
                    material(materials, "transcript", "TRANSCRIPT", "AFTER_SUBMIT")
                            .putObject("body")
                            .putArray("segments");
            for (JsonNode line : data.remove("transcript")) {
                segments.addObject()
                        .put("type", "speech")
                        .put("speaker", line.path("speaker").asText())
                        .put("text", line.path("text").asText());
            }
        }
        List<String> blankKeys = new ArrayList<>();
        int documents = 0;
        for (JsonNode doc : data.path("documents")) {
            documents++;
            String baseKey = "doc" + documents;
            boolean hasText = !doc.path("text").asText("").isBlank();
            boolean hasImage = doc.hasNonNull("image") && !doc.path("image").asText("").isBlank();
            if (!hasText && !hasImage) {
                errors.add(
                        new QuestionBankJsonParser.FieldError(
                                "materials",
                                key
                                        + ": tài liệu #"
                                        + documents
                                        + " cần ít nhất text hoặc image."));
                continue;
            }
            if (hasText) {
                document(doc, materials, baseKey, blankKeys);
            }
            if (hasImage) {
                readingDocumentImage(doc, materials, hasText ? baseKey + "_img" : baseKey);
            }
        }
        data.remove("documents");
        // File tự khai "materials" đầy đủ thì giữ nguyên
        if (!materials.isEmpty()) {
            data.set("materials", materials);
        }

        int index = 0;
        for (JsonNode node : data.path("children")) {
            if (!(node instanceof ObjectNode child)) {
                errors.add(
                        new QuestionBankJsonParser.FieldError(
                                "children", key + ": mỗi câu con phải là một object."));
                continue;
            }
            index++;
            child.put("category", data.path("category").asText());
            child.set("part_number", data.get("part_number"));
            question(child, key + "#" + index);
            if (part == 6 && !child.has("blank_key") && index <= blankKeys.size()) {
                child.put("blank_key", blankKeys.get(index - 1));
            }
            if (transcript && !child.has("evidence")) {
                child.putArray("evidence").addObject().put("material_key", "transcript");
            }
            if (!child.has("refs")) {
                if (part == 6 && documents > 0) {
                    child.putArray("refs").addObject().put("material_key", "doc1");
                } else if (graphic && "GRAPHIC".equals(child.path("question_kind").asText())) {
                    child.putArray("refs").addObject().put("material_key", "graphic");
                }
            }
        }
    }

    /** Văn bản thuần: mỗi đoạn cách nhau một dòng trống, ô trống viết {{blank:b1}}. */
    private void document(
            JsonNode source, ArrayNode materials, String key, List<String> blankKeys) {
        ObjectNode body = material(materials, key, "RICH_TEXT", "BEFORE_SUBMIT").putObject("body");
        body.put("document_kind", source.path("kind").asText("NOTICE"));
        if (source.hasNonNull("title")) {
            body.set("title", source.get("title"));
        }
        ArrayNode blocks = body.putArray("blocks");
        for (String paragraph : source.path("text").asText().split("\\R\\s*\\R")) {
            if (paragraph.isBlank()) {
                continue;
            }
            ArrayNode inlines = blocks.addObject().put("type", "paragraph").putArray("inlines");
            Matcher matcher = BLANK.matcher(paragraph);
            int from = 0;
            while (matcher.find()) {
                text(inlines, paragraph.substring(from, matcher.start()));
                inlines.addObject().put("type", "blank").put("blank_key", matcher.group(1));
                blankKeys.add(matcher.group(1));
                from = matcher.end();
            }
            text(inlines, paragraph.substring(from));
        }
    }

    private static void text(ArrayNode inlines, String text) {
        if (!text.isEmpty()) {
            inlines.addObject().put("type", "text").put("text", text);
        }
    }

    private void readingDocumentImage(JsonNode source, ArrayNode materials, String key) {
        String filename = source.path("image").asText("");
        MediaRef ref = find(filename, "IMAGE");
        String alt = source.path("image_alt").asText("");
        if (alt.isBlank()) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "materials",
                            "image_alt (mô tả ảnh) là bắt buộc khi tài liệu có image."));
        }
        ObjectNode material = material(materials, key, "IMAGE", "BEFORE_SUBMIT");
        ObjectNode body =
                material.putObject("body")
                        .put("alt_text", alt)
                        .put("document_role", "READING_DOCUMENT");
        if (source.hasNonNull("kind")) {
            body.put("document_kind", source.path("kind").asText());
        }
        if (source.hasNonNull("title")) {
            body.set("title", source.get("title"));
        }
        if (ref != null) {
            material.put("media_asset_id", ref.id().toString());
        }
    }

    private boolean image(ObjectNode data, ArrayNode materials, String key) {
        if (!data.has("image")) {
            return false;
        }
        MediaRef ref = find(data.remove("image").asText(), "IMAGE");
        String alt = data.path("image_alt").asText("");
        data.remove("image_alt");
        if (alt.isBlank()) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "materials", "image_alt (mô tả ảnh) là bắt buộc khi có image."));
        }
        ObjectNode material = material(materials, key, "IMAGE", "BEFORE_SUBMIT");
        material.putObject("body").put("alt_text", alt);
        if (ref != null) {
            material.put("media_asset_id", ref.id().toString());
        }
        return true;
    }

    private void audio(ObjectNode data, ArrayNode materials) {
        if (!data.has("audio")) {
            return;
        }
        String filename = data.remove("audio").asText();
        MediaRef ref = find(filename, "AUDIO");
        int seconds = data.path("audio_seconds").asInt(0);
        data.remove("audio_seconds");
        if (seconds <= 0 && ref != null && ref.durationMs() != null) {
            seconds = Math.max(1, (ref.durationMs() + 999) / 1000);
        }
        if (seconds <= 0 && ref != null) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "materials",
                            "Không rõ thời lượng của " + filename + ": thêm audio_seconds."));
        }
        ObjectNode material = material(materials, "audio", "AUDIO", "BEFORE_SUBMIT");
        material.putObject("body").put("duration_seconds", seconds);
        if (ref != null) {
            material.put("media_asset_id", ref.id().toString());
        }
    }

    private MediaRef find(String filename, String mediaType) {
        List<MediaRef> found =
                media.apply(filename).stream()
                        .filter(ref -> mediaType.equals(ref.mediaType()))
                        .toList();
        if (found.size() != 1) {
            errors.add(
                    new QuestionBankJsonParser.FieldError(
                            "materials",
                            found.isEmpty()
                                    ? "Chưa tải lên file " + mediaType + " tên " + filename + "."
                                    : "Có nhiều file tên "
                                            + filename
                                            + ": lưu trữ bớt bản trùng."));
            return null;
        }
        return found.getFirst();
    }

    private static ObjectNode material(
            ArrayNode materials, String key, String type, String visibility) {
        return materials
                .addObject()
                .put("material_key", key)
                .put("material_type", type)
                .put("visibility", visibility)
                .put("position", materials.size());
    }

    private static void move(ObjectNode data, String from, String to) {
        if (data.has(from)) {
            data.set(to, data.remove(from));
        }
    }

    private static void putIfMissing(ObjectNode data, String field, String value) {
        if (!data.has(field)) {
            data.put(field, value);
        }
    }
}
