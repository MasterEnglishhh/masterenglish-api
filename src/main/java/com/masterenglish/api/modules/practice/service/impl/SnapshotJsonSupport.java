package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Shared JSON snapshot validation helpers across QUESTION, QUESTION_GROUP, and PRACTICE_SET. */
final class SnapshotJsonSupport {

    static final Set<String> MATERIAL_FIELDS =
            Set.of(
                    "material_key",
                    "material_type",
                    "visibility",
                    "position",
                    "media_asset_id",
                    "body");
    static final Set<String> MATERIAL_TYPES =
            Set.of("AUDIO", "IMAGE", "RICH_TEXT", "CHAT", "TABLE", "TRANSCRIPT");
    static final Set<String> VISIBILITIES = Set.of("BEFORE_SUBMIT", "AFTER_SUBMIT");
    static final Set<String> REF_FIELDS = Set.of("material_key", "anchor");
    static final Set<String> DIFFICULTIES = Set.of("EASY", "MEDIUM", "HARD");
    static final Pattern SPEAKER_PATTERN = Pattern.compile("^(N|[MW]-(Am|Br|Cn|Au))$");
    static final Pattern DOCUMENT_KEY_PATTERN = Pattern.compile("^[a-z][a-z0-9_-]{0,31}$");
    static final Pattern BLANK_KEY_PATTERN = Pattern.compile("^b[1-9]$");
    static final Pattern CLOCK_TIME_PATTERN =
            Pattern.compile(
                    "^((0?[1-9]|1[0-2]):[0-5][0-9] (A\\.M\\.|P\\.M\\.)|([01]?[0-9]|2[0-3]):[0-5][0-9])$");
    static final Pattern HTML = Pattern.compile("<\\s*/?\\s*[a-zA-Z!]");
    static final Pattern EMAIL_HEADER_ANGLE = Pattern.compile("<\\s*[a-zA-Z]");
    private static final Set<String> AUDIO_BODY_FIELDS =
            Set.of("duration_seconds", "directions_text");
    private static final Set<String> IMAGE_BODY_FIELDS =
            Set.of("alt_text", "caption", "document_role", "document_kind", "title");
    private static final Set<String> IMAGE_DOCUMENT_ROLES =
            Set.of("READING_DOCUMENT", "ILLUSTRATION");
    private static final Set<String> TABLE_BODY_FIELDS =
            Set.of("title", "headers", "rows", "caption");
    private static final Set<String> CHAT_BODY_FIELDS = Set.of("channel", "title", "messages");
    private static final Set<String> CHAT_CHANNELS = Set.of("TEXT_MESSAGE", "ONLINE_CHAT");
    private static final Set<String> CHAT_MESSAGE_FIELDS =
            Set.of("anchor", "author", "time", "text");
    private static final Set<String> RICH_TEXT_BODY_FIELDS =
            Set.of("document_kind", "title", "header", "blocks");
    private static final Set<String> DOCUMENT_KINDS =
            Set.of(
                    "EMAIL",
                    "LETTER",
                    "MEMO",
                    "NOTICE",
                    "ANNOUNCEMENT",
                    "ADVERTISEMENT",
                    "ARTICLE",
                    "REVIEW",
                    "INFORMATION",
                    "FORM",
                    "INVOICE",
                    "WEB_PAGE",
                    "SCHEDULE",
                    "INSTRUCTIONS",
                    "EXPLANATION",
                    "OTHER");
    private static final Set<String> EMAIL_HEADER_FIELDS =
            Set.of("from", "to", "cc", "subject", "date");
    private static final Set<String> HEADING_BLOCK_FIELDS = Set.of("type", "level", "inlines");
    private static final Set<String> PARAGRAPH_BLOCK_FIELDS = Set.of("type", "inlines");
    private static final Set<String> LIST_BLOCK_FIELDS = Set.of("type", "ordered", "items");
    private static final Set<String> LIST_ITEM_FIELDS = Set.of("inlines");
    private static final Set<String> INLINE_TEXT_FIELDS = Set.of("type", "text", "marks");
    private static final Set<String> INLINE_BLANK_FIELDS = Set.of("type", "blank_key");
    private static final Set<String> INLINE_INSERT_FIELDS = Set.of("type", "position");
    private static final Set<String> INLINE_BREAK_FIELDS = Set.of("type");
    private static final Set<String> INLINE_MARKS = Set.of("BOLD", "ITALIC", "UNDERLINE");

    private SnapshotJsonSupport() {}

    record ParsedMaterials(List<RawMaterial> materials, Map<UUID, MediaDescriptor> media) {}

    static ParsedMaterials parseAndValidateMaterials(
            JsonNode materialsNode, ContentEvents contentEvents, String fieldPrefix) {
        if (materialsNode == null || materialsNode.isMissingNode() || materialsNode.isNull()) {
            return new ParsedMaterials(List.of(), Map.of());
        }
        if (!materialsNode.isArray() || materialsNode.size() > 20) {
            throw fail(fieldPrefix + " phải là mảng tối đa 20 phần tử.");
        }
        if (materialsNode.isEmpty()) {
            return new ParsedMaterials(List.of(), Map.of());
        }

        Set<String> keys = new HashSet<>();
        Set<Integer> positions = new HashSet<>();
        Set<UUID> mediaIds = new LinkedHashSet<>();
        List<RawMaterial> rawList = new ArrayList<>(materialsNode.size());

        for (JsonNode m : materialsNode) {
            if (!m.isObject()) {
                throw fail("Mỗi material phải là object.");
            }
            rejectUnknown(m, MATERIAL_FIELDS, "material field");
            String key = text(m, "material_key");
            if (key == null || !DOCUMENT_KEY_PATTERN.matcher(key).matches()) {
                throw fail("material_key không hợp lệ.");
            }
            if (!keys.add(key)) {
                throw fail("material_key không được trùng nhau.");
            }
            String materialType = text(m, "material_type");
            if (materialType == null || !MATERIAL_TYPES.contains(materialType)) {
                throw fail("material_type không hợp lệ.");
            }
            String visibility = text(m, "visibility");
            if (visibility == null || !VISIBILITIES.contains(visibility)) {
                throw fail("visibility phải là BEFORE_SUBMIT hoặc AFTER_SUBMIT.");
            }
            JsonNode posNode = m.path("position");
            if (!posNode.isInt()
                    || posNode.asInt() < 1
                    || posNode.asInt() > 20
                    || !positions.add(posNode.asInt())) {
                throw fail("materials.position phải là số nguyên duy nhất từ 1 đến 20.");
            }

            boolean mediaRequired = "AUDIO".equals(materialType) || "IMAGE".equals(materialType);
            JsonNode mediaNode = m.get("media_asset_id");
            UUID mediaId = null;
            if (mediaRequired) {
                mediaId =
                        uuid(
                                m.path("media_asset_id"),
                                "media_asset_id phải là UUID cho material AUDIO/IMAGE.");
                if (!"BEFORE_SUBMIT".equals(visibility)) {
                    throw fail("Material AUDIO/IMAGE chỉ nhận visibility BEFORE_SUBMIT.");
                }
                mediaIds.add(mediaId);
            } else if (mediaNode != null && !mediaNode.isNull()) {
                throw fail("Chỉ material AUDIO/IMAGE mới có media_asset_id.");
            }

            if ("TRANSCRIPT".equals(materialType) && !"AFTER_SUBMIT".equals(visibility)) {
                throw fail("Material TRANSCRIPT phải có visibility AFTER_SUBMIT.");
            }

            JsonNode bodyNode = m.path("body");
            if (!bodyNode.isObject()) {
                throw fail("materials.body phải là JSON object.");
            }
            validateMaterialBodyDetails(materialType, bodyNode);

            rawList.add(
                    new RawMaterial(
                            key,
                            materialType,
                            visibility,
                            posNode.asInt(),
                            mediaId,
                            bodyNode.toString()));
        }

        Map<UUID, MediaDescriptor> described =
                mediaIds.isEmpty() ? Map.of() : contentEvents.describeMedia(mediaIds);
        for (RawMaterial rm : rawList) {
            if (rm.mediaAssetId() != null) {
                MediaDescriptor d = described.get(rm.mediaAssetId());
                if (d == null || !"READY".equals(d.status())) {
                    throw fail("Media asset phải tồn tại ở trạng thái READY: " + rm.mediaAssetId());
                }
                if (!rm.materialType().equals(d.mediaType())) {
                    throw fail("mediaType của media_asset không khớp với material_type.");
                }
                if ("AUDIO".equals(rm.materialType())
                        && (d.fileSizeBytes() <= 0
                                || d.fileSizeBytes() > SourceIntegrityValidator.MAX_AUDIO_BYTES)) {
                    throw fail("AUDIO media_asset vượt quá giới hạn dung lượng 20 MiB.");
                }
            }
        }
        return new ParsedMaterials(rawList, new HashMap<>(described));
    }

    private static void validateMaterialBodyDetails(String materialType, JsonNode body) {
        switch (materialType) {
            case "AUDIO" -> {
                rejectUnknown(body, AUDIO_BODY_FIELDS, "AudioBody field");
                JsonNode dur = body.path("duration_seconds");
                if (!dur.isInt() || dur.asInt() < 1 || dur.asInt() > 3600) {
                    throw fail("AudioBody phải có duration_seconds là số nguyên từ 1 đến 3600.");
                }
                optionalPlainText(body, "directions_text", 2000);
            }
            case "IMAGE" -> {
                rejectUnknown(body, IMAGE_BODY_FIELDS, "ImageBody field");
                plainText(body, "alt_text", 500);
                optionalPlainText(body, "caption", 300);
                optionalPlainText(body, "title", 200);
                if (body.hasNonNull("document_role")) {
                    String role = text(body, "document_role");
                    if (role == null || !IMAGE_DOCUMENT_ROLES.contains(role)) {
                        throw fail(
                                "ImageBody.document_role chỉ nhận READING_DOCUMENT hoặc ILLUSTRATION.");
                    }
                }
                if (body.hasNonNull("document_kind")) {
                    String kind = text(body, "document_kind");
                    if (kind == null || !DOCUMENT_KINDS.contains(kind)) {
                        throw fail("ImageBody.document_kind không hợp lệ.");
                    }
                }
            }
            case "RICH_TEXT" -> validateRichTextBody(body);
            case "TABLE" -> validateTableBody(body);
            case "CHAT" -> validateChatBody(body);
            case "TRANSCRIPT" -> {
                JsonNode segments = body.path("segments");
                if (!segments.isArray() || segments.isEmpty() || segments.size() > 400) {
                    throw fail("TranscriptBody.segments phải có từ 1 đến 400 phần tử.");
                }
                for (JsonNode seg : segments) {
                    if ("speech".equals(seg.path("type").asText(""))) {
                        String speaker = text(seg, "speaker");
                        if (speaker == null || !SPEAKER_PATTERN.matcher(speaker).matches()) {
                            throw fail("speaker không đúng định dạng nhãn thoại.");
                        }
                        plainText(seg, "text", 4000);
                    }
                }
            }
            default -> throw fail("Unsupported material_type: " + materialType);
        }
    }

    private static void validateTableBody(JsonNode body) {
        rejectUnknown(body, TABLE_BODY_FIELDS, "TableBody field");
        optionalPlainText(body, "title", 200);
        optionalPlainText(body, "caption", 300);

        JsonNode headers = body.path("headers");
        if (!headers.isArray() || headers.isEmpty() || headers.size() > 10) {
            throw fail("TableBody.headers phải có từ 1 đến 10 phần tử.");
        }
        for (JsonNode h : headers) {
            if (!h.isTextual() || h.asText().isBlank()) {
                throw fail("TableBody.headers chỉ nhận chuỗi khác rỗng.");
            }
            checkPlainBounds("TableBody.headers", h.asText(), 100);
        }

        JsonNode rows = body.path("rows");
        if (!rows.isArray() || rows.isEmpty() || rows.size() > 50) {
            throw fail("TableBody.rows phải có từ 1 đến 50 hàng.");
        }
        for (JsonNode row : rows) {
            if (!row.isArray() || row.isEmpty() || row.size() > 10) {
                throw fail("Mỗi hàng TableBody.rows phải có từ 1 đến 10 ô.");
            }
            for (JsonNode cell : row) {
                if (!cell.isTextual()) {
                    throw fail("Mỗi ô trong TableBody.rows phải là chuỗi.");
                }
                checkPlainBounds("TableBody.rows", cell.asText(), 500);
            }
        }
    }

    private static void validateChatBody(JsonNode body) {
        rejectUnknown(body, CHAT_BODY_FIELDS, "ChatBody field");
        String channel = text(body, "channel");
        if (channel == null || !CHAT_CHANNELS.contains(channel)) {
            throw fail("ChatBody.channel không hợp lệ.");
        }
        optionalPlainText(body, "title", 200);

        JsonNode messages = body.path("messages");
        if (!messages.isArray() || messages.size() < 2 || messages.size() > 60) {
            throw fail("ChatBody.messages phải có từ 2 đến 60 tin nhắn.");
        }
        for (JsonNode msg : messages) {
            if (!msg.isObject()) {
                throw fail("Mỗi tin nhắn trong ChatBody.messages phải là object.");
            }
            rejectUnknown(msg, CHAT_MESSAGE_FIELDS, "ChatMessage field");
            String anchor = text(msg, "anchor");
            if (anchor == null || !DOCUMENT_KEY_PATTERN.matcher(anchor).matches()) {
                throw fail("ChatMessage.anchor không hợp lệ.");
            }
            plainText(msg, "author", 100);
            String time = text(msg, "time");
            if (time == null || !CLOCK_TIME_PATTERN.matcher(time).matches()) {
                throw fail("ChatMessage.time không đúng định dạng giờ.");
            }
            plainText(msg, "text", 2000);
        }
    }

    private static void validateRichTextBody(JsonNode body) {
        rejectUnknown(body, RICH_TEXT_BODY_FIELDS, "RichTextBody field");
        String docKind = text(body, "document_kind");
        if (docKind == null || !DOCUMENT_KINDS.contains(docKind)) {
            throw fail("RichTextBody.document_kind không hợp lệ.");
        }
        optionalPlainText(body, "title", 200);

        JsonNode headerNode = body.get("header");
        if (headerNode != null && !headerNode.isNull()) {
            if (!headerNode.isObject() || headerNode.isEmpty()) {
                throw fail("RichTextBody.header phải là object khác rỗng.");
            }
            rejectUnknown(headerNode, EMAIL_HEADER_FIELDS, "header field");
            optionalPlainText(headerNode, "from", 300);
            optionalPlainText(headerNode, "to", 300);
            optionalPlainText(headerNode, "cc", 300);
            optionalPlainText(headerNode, "subject", 300);
            optionalPlainText(headerNode, "date", 100);
            if ("EMAIL".equals(docKind)) {
                for (Iterator<JsonNode> it = headerNode.elements(); it.hasNext(); ) {
                    JsonNode v = it.next();
                    if (v.isTextual() && EMAIL_HEADER_ANGLE.matcher(v.asText()).find()) {
                        throw fail("Header email không được chứa '<' theo sau là chữ cái (V-11).");
                    }
                }
            }
        }

        JsonNode blocks = body.path("blocks");
        if (!blocks.isArray() || blocks.isEmpty() || blocks.size() > 200) {
            throw fail("RichTextBody.blocks phải có từ 1 đến 200 phần tử.");
        }
        for (JsonNode block : blocks) {
            validateRichTextBlock(block);
        }
    }

    private static void validateRichTextBlock(JsonNode block) {
        if (!block.isObject()) {
            throw fail("Mỗi phần tử RichTextBody.blocks phải là object.");
        }
        String type = text(block, "type");
        if (type == null) {
            throw fail("RichTextBody.blocks[].type là bắt buộc.");
        }
        switch (type) {
            case "heading" -> {
                rejectUnknown(block, HEADING_BLOCK_FIELDS, "heading block field");
                JsonNode level = block.path("level");
                if (!level.isInt() || level.asInt() < 1 || level.asInt() > 3) {
                    throw fail("heading block phải có level từ 1 đến 3.");
                }
                validateInlines(block.path("inlines"));
            }
            case "paragraph" -> {
                rejectUnknown(block, PARAGRAPH_BLOCK_FIELDS, "paragraph block field");
                validateInlines(block.path("inlines"));
            }
            case "list" -> {
                rejectUnknown(block, LIST_BLOCK_FIELDS, "list block field");
                if (!block.path("ordered").isBoolean()) {
                    throw fail("list block phải có ordered kiểu boolean.");
                }
                JsonNode items = block.path("items");
                if (!items.isArray() || items.isEmpty() || items.size() > 50) {
                    throw fail("list block items phải có từ 1 đến 50 phần tử.");
                }
                for (JsonNode item : items) {
                    if (!item.isObject()) {
                        throw fail("Mỗi item trong list block phải là object.");
                    }
                    rejectUnknown(item, LIST_ITEM_FIELDS, "list item field");
                    validateInlines(item.path("inlines"));
                }
            }
            default -> throw fail("RichTextBody.blocks[].type không hợp lệ: " + type);
        }
    }

    private static void validateInlines(JsonNode inlines) {
        if (!inlines.isArray() || inlines.isEmpty() || inlines.size() > 400) {
            throw fail("inlines phải có từ 1 đến 400 phần tử.");
        }
        for (JsonNode inline : inlines) {
            if (!inline.isObject()) {
                throw fail("Mỗi inline phải là object.");
            }
            String type = text(inline, "type");
            if (type == null) {
                throw fail("inline.type là bắt buộc.");
            }
            switch (type) {
                case "text" -> {
                    rejectUnknown(inline, INLINE_TEXT_FIELDS, "text inline field");
                    plainText(inline, "text", 4000);
                    JsonNode marks = inline.get("marks");
                    if (marks != null && !marks.isNull()) {
                        if (!marks.isArray()) {
                            throw fail("inline.marks phải là mảng.");
                        }
                        Set<String> seen = new HashSet<>();
                        for (JsonNode mark : marks) {
                            if (!mark.isTextual()
                                    || !INLINE_MARKS.contains(mark.asText())
                                    || !seen.add(mark.asText())) {
                                throw fail("inline.marks không hợp lệ hoặc bị trùng.");
                            }
                        }
                    }
                }
                case "blank" -> {
                    rejectUnknown(inline, INLINE_BLANK_FIELDS, "blank inline field");
                    String blankKey = text(inline, "blank_key");
                    if (blankKey == null || !BLANK_KEY_PATTERN.matcher(blankKey).matches()) {
                        throw fail("inline.blank_key không hợp lệ.");
                    }
                }
                case "insert" -> {
                    rejectUnknown(inline, INLINE_INSERT_FIELDS, "insert inline field");
                    JsonNode pos = inline.path("position");
                    if (!pos.isInt() || pos.asInt() < 1 || pos.asInt() > 4) {
                        throw fail("inline.position phải từ 1 đến 4.");
                    }
                }
                case "line_break" -> rejectUnknown(inline, INLINE_BREAK_FIELDS, "line_break field");
                default -> throw fail("inline.type không hợp lệ: " + type);
            }
        }
    }

    static List<SealRef> parseRefs(JsonNode node, String fieldName) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        if (!node.isArray() || node.size() > 10) {
            throw fail(fieldName + " phải là mảng tối đa 10 phần tử.");
        }
        List<SealRef> out = new ArrayList<>(node.size());
        for (JsonNode ref : node) {
            if (!ref.isObject()) {
                throw fail("Mỗi phần tử " + fieldName + " phải là object.");
            }
            rejectUnknown(ref, REF_FIELDS, fieldName + " field");
            String key = text(ref, "material_key");
            if (key == null || !DOCUMENT_KEY_PATTERN.matcher(key).matches()) {
                throw fail(fieldName + ".material_key không hợp lệ.");
            }
            String anchor = nullableText(ref, "anchor");
            out.add(new SealRef(key, anchor));
        }
        return out;
    }

    static void rejectUnknown(JsonNode node, Set<String> allowed, String label) {
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw fail("Unsupported " + label + ": " + name);
            }
        }
    }

    static void requireText(JsonNode node, String field, String message) {
        JsonNode value = node.path(field);
        if (!value.isTextual() || value.asText().isBlank()) {
            throw fail(message);
        }
    }

    static void requireAbsentOrNull(JsonNode node, String field, String message) {
        if (node.has(field) && !node.get(field).isNull()) {
            throw fail(message);
        }
    }

    static void requireAbsentOrEmptyArray(JsonNode node, String field, String message) {
        if (node.has(field) && (!node.get(field).isArray() || node.get(field).size() > 0)) {
            throw fail(message);
        }
    }

    static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : null;
    }

    static String nullableText(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.isTextual() ? value.asText() : null;
    }

    static void plainText(JsonNode node, String field, int max) {
        String value = text(node, field);
        if (value == null || value.isBlank()) {
            throw fail(field + " là bắt buộc.");
        }
        checkPlainBounds(field, value, max);
    }

    static void optionalPlainText(JsonNode node, String field, int max) {
        JsonNode valueNode = node.get(field);
        if (valueNode == null || valueNode.isNull()) {
            return;
        }
        if (!valueNode.isTextual() || valueNode.asText().isBlank()) {
            throw fail(field + " phải là chuỗi khác rỗng nếu được cung cấp.");
        }
        checkPlainBounds(field, valueNode.asText(), max);
    }

    private static void checkPlainBounds(String field, String value, int max) {
        if (value.length() > max) {
            throw fail(field + " vượt quá " + max + " ký tự.");
        }
        if (HTML.matcher(value).find()) {
            throw fail(field + " không được chứa thẻ HTML.");
        }
    }

    static UUID uuid(JsonNode node, String message) {
        if (!node.isTextual()) {
            throw fail(message);
        }
        try {
            return UUID.fromString(node.asText());
        } catch (IllegalArgumentException ex) {
            throw fail(message);
        }
    }

    static BusinessException fail(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }
}
