package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.validation.NoHtmlValidator;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class QuestionBankJsonParser {

    private static final Pattern BLANK_PATTERN = Pattern.compile("\\{\\{blank:([^}]+)\\}\\}");

    private static final Set<String> ROOT_ALLOWED_FIELDS =
            Set.of("schema_version", "items", "metadata", "namespace", "source_id", "set");
    private static final Set<String> ROW_COMMON_FIELDS =
            Set.of(
                    "type",
                    "external_key",
                    "source_id",
                    "category",
                    "part_number",
                    "question_type_code",
                    "practice_mode",
                    "difficulty",
                    "prompt",
                    "options",
                    "answer_key",
                    "explanation",
                    "materials",
                    "topic_ids",
                    "word_sense_ids",
                    "group_type",
                    "title",
                    "children");

    private final ObjectMapper mapper;

    public QuestionBankJsonParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    record FieldError(String field, String message) {}

    public record ParsedRow(
            int rowNumber,
            String inputHash,
            String externalKey,
            String payloadJson,
            String status,
            String errorsJson,
            UUID sourceId,
            String type) {}

    public record ParseResult(
            List<ParsedRow> rows, int totalRows, int validRows, int invalidRows) {}

    public ParseResult parse(
            byte[] jsonBytes,
            Set<UUID> existingSourceIds,
            Function<String, List<SimpleImportNormalizer.MediaRef>> mediaByFilename) {
        if (jsonBytes == null || jsonBytes.length == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "JSON file is empty");
        }

        // Strict UTF-8 validation
        try {
            CharsetDecoder decoder =
                    StandardCharsets.UTF_8
                            .newDecoder()
                            .onMalformedInput(CodingErrorAction.REPORT)
                            .onUnmappableCharacter(CodingErrorAction.REPORT);
            decoder.decode(ByteBuffer.wrap(jsonBytes));
        } catch (CharacterCodingException e) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "File contains invalid UTF-8 byte sequence.");
        }

        JsonNode root;
        try {
            root = mapper.readTree(jsonBytes);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Malformed JSON content.");
        }

        if (!root.isObject()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "JSON root must be an object with schema_version and items.");
        }

        if (jsonDepth(root) > 10) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "JSON nesting depth exceeds maximum limit of 10.");
        }

        for (Iterator<String> it = root.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            if (!ROOT_ALLOWED_FIELDS.contains(field)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Unsupported root field: " + field);
            }
        }

        if (!root.hasNonNull("schema_version") || root.path("schema_version").asInt() != 1) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "schema_version must be 1.");
        }

        if (!root.hasNonNull("items") || !root.path("items").isArray()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "items array is required.");
        }

        JsonNode items = root.path("items");
        if (items.size() > 5000) {
            throw new BusinessException(
                    ErrorCode.PAYLOAD_TOO_LARGE, "Item count exceeds 5,000 logical items limit.");
        }

        String defaultSourceId = text(root, "source_id");
        if (root.has("set")) {
            validateSet(root.path("set"), defaultSourceId, existingSourceIds);
        }

        List<ParsedRow> parsedRows = new ArrayList<>(items.size());
        Set<String> seenExternalKeys = new HashSet<>();
        int validCount = 0;
        int invalidCount = 0;

        for (int i = 0; i < items.size(); i++) {
            int rowNumber = i + 1;
            JsonNode itemNode = items.get(i);
            List<FieldError> errors = new ArrayList<>();

            if (!itemNode.isObject()) {
                parsedRows.add(
                        new ParsedRow(
                                rowNumber,
                                sha256Hex("invalid_row_" + rowNumber),
                                "row_" + rowNumber,
                                "{}",
                                "INVALID",
                                serializeErrors(
                                        List.of(
                                                new FieldError(
                                                        "item",
                                                        "Mỗi item phải là một JSON object."))),
                                null,
                                "UNKNOWN"));
                invalidCount++;
                continue;
            }

            // Băm theo dòng gốc: dạng rút gọn sinh id mới ở mỗi lần phân tích
            String inputHash = sha256Hex(itemNode.toString());
            if (SimpleImportNormalizer.isSimple(itemNode)) {
                itemNode =
                        SimpleImportNormalizer.normalize(
                                (ObjectNode) itemNode, defaultSourceId, mediaByFilename, errors);
            } else if (defaultSourceId != null
                    && !defaultSourceId.isBlank()
                    && !itemNode.hasNonNull("source_id")
                    && !itemNode.hasNonNull("source_ids")) {
                ((ObjectNode) itemNode).put("source_id", defaultSourceId);
            }

            String externalKey = text(itemNode, "external_key");
            if (externalKey == null || externalKey.isBlank()) {
                err(errors, "external_key", "external_key là bắt buộc.");
                externalKey = "row_" + rowNumber;
            } else if (externalKey.length() > 80) {
                err(errors, "external_key", "external_key không được vượt quá 80 ký tự.");
            } else if (!seenExternalKeys.add(externalKey)) {
                err(errors, "external_key", "external_key bị trùng lặp: " + externalKey);
            }

            UUID sourceId = null;
            if (itemNode.hasNonNull("source_id")) {
                try {
                    sourceId = UUID.fromString(itemNode.path("source_id").asText().strip());
                    if (!existingSourceIds.contains(sourceId)) {
                        err(
                                errors,
                                "source_id",
                                "source_id không tồn tại hoặc không ACTIVE: " + sourceId);
                    }
                } catch (Exception ex) {
                    err(errors, "source_id", "source_id không phải là UUID hợp lệ.");
                }
            }

            String type = text(itemNode, "type");
            if (type == null) {
                if (itemNode.has("children") || itemNode.has("group_type")) {
                    type = "QUESTION_GROUP";
                } else {
                    type = "QUESTION";
                }
            } else if (!Set.of("QUESTION", "QUESTION_GROUP").contains(type)) {
                err(errors, "type", "type chỉ nhận QUESTION hoặc QUESTION_GROUP.");
            }

            if ("QUESTION".equals(type)) {
                validateQuestionItem(itemNode, false, errors);
            } else if ("QUESTION_GROUP".equals(type)) {
                validateQuestionGroupItem(itemNode, errors, existingSourceIds);
            }

            String status = errors.isEmpty() ? "VALID" : "INVALID";
            String errorsJson = errors.isEmpty() ? null : serializeErrors(errors);

            if (errors.isEmpty()) {
                validCount++;
            } else {
                invalidCount++;
            }

            parsedRows.add(
                    new ParsedRow(
                            rowNumber,
                            inputHash,
                            externalKey,
                            itemNode.toString(),
                            status,
                            errorsJson,
                            sourceId,
                            type));
        }

        return new ParseResult(parsedRows, items.size(), validCount, invalidCount);
    }

    private void validateSet(JsonNode set, String defaultSourceId, Set<UUID> existingSourceIds) {
        String title = text(set, "title");
        if (title == null
                || title.isBlank()
                || title.length() > 200
                || NoHtmlValidator.containsHtmlOrControlChars(title)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "set.title là bắt buộc, tối đa 200 ký tự.");
        }
        String sourceId = set.hasNonNull("source_id") ? text(set, "source_id") : defaultSourceId;
        try {
            if (sourceId == null || !existingSourceIds.contains(UUID.fromString(sourceId))) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "set cần source_id của một nguồn đang dùng được.");
        }
    }

    private void validateQuestionItem(
            JsonNode qNode, boolean isChildOfGroup, List<FieldError> errors) {
        String category = text(qNode, "category");
        if (category == null || !Set.of("VOCABULARY", "GRAMMAR", "TOEIC").contains(category)) {
            err(errors, "category", "category phải là VOCABULARY, GRAMMAR hoặc TOEIC.");
        }

        Integer part = qNode.hasNonNull("part_number") ? qNode.path("part_number").asInt() : null;
        if ("TOEIC".equals(category)) {
            if (!isChildOfGroup) {
                if (part == null || (part != 1 && part != 2 && part != 5)) {
                    err(
                            errors,
                            "part_number",
                            "Câu hỏi độc lập TOEIC chỉ áp dụng cho Part 1, 2 hoặc 5.");
                }
            } else {
                if (part != null && (part < 1 || part > 7)) {
                    err(errors, "part_number", "part_number TOEIC không hợp lệ: " + part);
                }
            }
        } else {
            if (part != null) {
                err(errors, "part_number", "part_number phải là null đối với non-TOEIC.");
            }
        }

        String prompt = text(qNode, "prompt");
        // Cùng luật với lúc xuất bản: TOEIC Part 1/2 chỉ nghe, Part 6 hỏi bằng ô trống
        boolean toeic = "TOEIC".equals(category);
        if (toeic && part != null && (part == 1 || part == 2)) {
            if (qNode.hasNonNull("prompt")) {
                err(errors, "prompt", "prompt phải để trống cho TOEIC Part 1 và Part 2.");
            }
        } else if (prompt == null || prompt.isBlank()) {
            if (!(toeic && part != null && part == 6)) {
                err(errors, "prompt", "prompt là bắt buộc.");
            }
        } else if (prompt.length() > 10000) {
            err(errors, "prompt", "prompt vượt quá 10000 ký tự.");
        } else if (NoHtmlValidator.containsHtmlOrControlChars(prompt)) {
            err(errors, "prompt", "prompt không được chứa thẻ HTML.");
        }

        String explanation = text(qNode, "explanation");
        if (explanation != null && explanation.length() > 20000) {
            err(errors, "explanation", "explanation vượt quá 20000 ký tự.");
        } else if (explanation != null && NoHtmlValidator.containsHtmlOrControlChars(explanation)) {
            err(errors, "explanation", "explanation không được chứa thẻ HTML.");
        }

        if (qNode.hasNonNull("options")) {
            JsonNode options = qNode.path("options");
            if (!options.isArray() || options.size() < 2 || options.size() > 6) {
                err(errors, "options", "options phải là mảng từ 2 đến 6 phần tử.");
            } else {
                Set<Integer> posSet = new HashSet<>();
                Set<String> idSet = new HashSet<>();
                for (JsonNode opt : options) {
                    if (!opt.isObject()) {
                        err(errors, "options", "Mỗi option phải là object.");
                        continue;
                    }
                    if (opt.hasNonNull("id")) {
                        String id = opt.path("id").asText().strip();
                        try {
                            UUID.fromString(id);
                        } catch (Exception ex) {
                            err(errors, "options", "options.id phải là UUID hợp lệ: " + id);
                        }
                        if (!idSet.add(id)) {
                            err(errors, "options", "options.id không được trùng: " + id);
                        }
                    } else {
                        err(errors, "options", "options.id là bắt buộc.");
                    }
                    int pos = opt.path("position").asInt();
                    if (pos < 1 || pos > 6 || !posSet.add(pos)) {
                        err(
                                errors,
                                "options",
                                "options.position phải là số nguyên duy nhất từ 1 đến 6.");
                    }
                    String body = text(opt, "body");
                    if (body == null || body.isBlank()) {
                        err(errors, "options", "options.body là bắt buộc.");
                    } else if (NoHtmlValidator.containsHtmlOrControlChars(body)) {
                        err(errors, "options", "options.body không được chứa thẻ HTML.");
                    }
                }
            }
        } else {
            err(errors, "options", "options là bắt buộc.");
        }

        if (!qNode.hasNonNull("answer_key")) {
            err(errors, "answer_key", "answer_key là bắt buộc.");
        }
    }

    private void validateQuestionGroupItem(
            JsonNode gNode, List<FieldError> errors, Set<UUID> existingSourceIds) {
        String category = text(gNode, "category");
        if (category == null || !Set.of("VOCABULARY", "GRAMMAR", "TOEIC").contains(category)) {
            err(errors, "category", "category phải là VOCABULARY, GRAMMAR hoặc TOEIC.");
        }

        Integer part = gNode.hasNonNull("part_number") ? gNode.path("part_number").asInt() : null;
        if ("TOEIC".equals(category)) {
            if (part == null || (part != 3 && part != 4 && part != 6 && part != 7)) {
                err(
                        errors,
                        "part_number",
                        "Nhóm câu hỏi TOEIC chỉ áp dụng cho Part 3, 4, 6 hoặc 7.");
            }
        } else {
            if (part != null) {
                err(errors, "part_number", "part_number phải là null đối với non-TOEIC.");
            }
        }

        String groupType = text(gNode, "group_type");
        if (groupType == null) {
            err(errors, "group_type", "group_type là bắt buộc.");
        }

        String title = text(gNode, "title");
        if (title == null || title.isBlank()) {
            err(errors, "title", "title là bắt buộc.");
        } else if (title.length() > 200) {
            err(errors, "title", "title vượt quá 200 ký tự.");
        } else if (NoHtmlValidator.containsHtmlOrControlChars(title)) {
            err(errors, "title", "title không được chứa thẻ HTML.");
        }

        Set<String> blankMarkers = new HashSet<>();
        boolean hasDocumentStimulus = false;
        if (gNode.hasNonNull("materials")) {
            JsonNode mats = gNode.path("materials");
            if (!mats.isArray() || mats.isEmpty() || mats.size() > 10) {
                err(errors, "materials", "materials phải là mảng từ 1 đến 10 phần tử.");
            } else {
                for (JsonNode m : mats) {
                    if (containsUnsafeHtmlInNode(m)) {
                        err(
                                errors,
                                "materials",
                                "materials không được chứa thẻ HTML hoặc ký tự điều khiển.");
                        break;
                    }
                    String matType = text(m, "material_type");
                    String role = text(m, "usage_role");
                    if ("TEXT".equals(matType) && "STIMULUS".equals(role)) {
                        String body = text(m, "body");
                        if (body != null) {
                            hasDocumentStimulus = true;
                            collectBlankMarkers(body, blankMarkers);
                        }
                    } else if ("RICH_TEXT".equals(matType)) {
                        hasDocumentStimulus = true;
                        collectRichTextBlanks(m.path("body"), blankMarkers);
                    }
                }
            }
        } else {
            err(errors, "materials", "materials là bắt buộc.");
        }

        if (gNode.hasNonNull("children")) {
            JsonNode children = gNode.path("children");
            if (!children.isArray() || children.isEmpty()) {
                err(errors, "children", "children phải là mảng câu hỏi con không rỗng.");
            } else {
                int count = children.size();
                if ("TOEIC".equals(category) && part != null) {
                    if ((part == 3 || part == 4) && count != 3) {
                        err(errors, "children", "TOEIC Part " + part + " yêu cầu đúng 3 câu hỏi.");
                    } else if (part == 6 && count != 4) {
                        err(errors, "children", "TOEIC Part 6 yêu cầu đúng 4 câu hỏi.");
                    } else if (part == 7 && (count < 2 || count > 5)) {
                        err(errors, "children", "TOEIC Part 7 yêu cầu từ 2 đến 5 câu hỏi.");
                    }
                }

                Set<String> blankKeys = new HashSet<>();
                for (int ci = 0; ci < children.size(); ci++) {
                    JsonNode child = children.get(ci);
                    if (child.hasNonNull("blank_key")) {
                        String key = child.path("blank_key").asText().strip();
                        if (!key.isBlank()) {
                            blankKeys.add(key);
                        }
                    }
                    if (child.has("options")) {
                        // Inline child validation
                        validateQuestionItem(child, true, errors);
                    }
                }

                if ("TOEIC".equals(category)
                        && part != null
                        && part == 6
                        && hasDocumentStimulus
                        && !blankMarkers.equals(blankKeys)) {
                    err(
                            errors,
                            "blank_key",
                            "Tập vị trí trống {{blank:<key>}} phải khớp chính xác với blank_key của"
                                    + " các câu hỏi con.");
                }
            }
        } else {
            err(errors, "children", "children là bắt buộc.");
        }
    }

    private static void err(List<FieldError> errors, String field, String message) {
        errors.add(new FieldError(field, message));
    }

    private static void collectBlankMarkers(String text, Set<String> out) {
        Matcher matcher = BLANK_PATTERN.matcher(text);
        while (matcher.find()) {
            out.add(matcher.group(1).trim());
        }
    }

    private static void collectRichTextBlanks(JsonNode body, Set<String> out) {
        if (body == null || !body.isObject()) {
            return;
        }
        for (JsonNode block : body.path("blocks")) {
            for (JsonNode inline : block.path("inlines")) {
                String inlineType = text(inline, "type");
                if ("blank".equals(inlineType)) {
                    String key =
                            inline.hasNonNull("blank_key")
                                    ? text(inline, "blank_key")
                                    : text(inline, "key");
                    if (key != null && !key.isBlank()) {
                        out.add(key);
                    }
                } else if ("text".equals(inlineType)) {
                    String value = text(inline, "text");
                    if (value != null) {
                        collectBlankMarkers(value, out);
                    }
                }
            }
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode val = node.path(field);
        return val.isTextual() ? val.asText().strip() : null;
    }

    private static boolean containsUnsafeHtmlInNode(JsonNode node) {
        if (node == null || node.isNull()) {
            return false;
        }
        if (node.isTextual()) {
            return NoHtmlValidator.containsHtmlOrControlChars(node.asText());
        }
        if (node.isContainerNode()) {
            for (JsonNode child : node) {
                if (containsUnsafeHtmlInNode(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    private String serializeErrors(List<FieldError> errors) {
        ArrayNode arr = mapper.createArrayNode();
        for (FieldError err : errors) {
            arr.addObject().put("field", err.field()).put("message", err.message());
        }
        return arr.toString();
    }

    private static int jsonDepth(JsonNode node) {
        if (node == null || !node.isContainerNode()) {
            return 0;
        }
        int max = 0;
        for (JsonNode child : node) {
            max = Math.max(max, jsonDepth(child));
        }
        return 1 + max;
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
