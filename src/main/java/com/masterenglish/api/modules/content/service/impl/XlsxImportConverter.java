package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.dhatim.fastexcel.reader.ReadableWorkbook;
import org.dhatim.fastexcel.reader.Row;
import org.dhatim.fastexcel.reader.Sheet;

/** Đổi tệp đề Excel (sheet SetInfo, Groups, Questions) sang JSON rút gọn. */
final class XlsxImportConverter {

    // shortcut: đủ cho một đề 200 câu; tăng khi cần nhập ngân hàng lớn bằng Excel
    private static final int MAX_ROWS = 2000;
    private static final int MAX_SET_INFO_ROWS = 50;
    private static final long MAX_UNCOMPRESSED_BYTES = 25L * 1024 * 1024;

    private XlsxImportConverter() {}

    /** xlsx là tệp zip nên bắt đầu bằng "PK"; JSON thì không bao giờ. */
    static boolean isXlsx(byte[] bytes) {
        return bytes.length > 1 && bytes[0] == 'P' && bytes[1] == 'K';
    }

    static byte[] toJson(byte[] xlsx, ObjectMapper mapper) {
        try {
            verifyUncompressedSize(xlsx);
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw invalid("Không đọc được tệp Excel.");
        }
        try (ReadableWorkbook workbook = new ReadableWorkbook(new ByteArrayInputStream(xlsx))) {
            ObjectNode root = mapper.createObjectNode();
            root.put("schema_version", 1);
            setInfo(workbook, root);

            Map<String, ObjectNode> groups = new LinkedHashMap<>();
            for (Map<String, String> row : table(workbook, "Groups", false)) {
                ObjectNode group = group(mapper, row);
                if (groups.put(row.getOrDefault("external_key", ""), group) != null) {
                    throw invalid("Sheet Groups bị trùng external_key.");
                }
            }

            ArrayNode items = root.putArray("items");
            for (Map<String, String> row : table(workbook, "Questions", true)) {
                String groupKey = row.get("group");
                ObjectNode question = question(mapper, row);
                if (groupKey == null) {
                    items.add(question);
                    continue;
                }
                ObjectNode group = groups.get(groupKey);
                if (group == null) {
                    throw invalid("Sheet Questions trỏ tới nhóm không có: " + groupKey);
                }
                // Nhóm đứng ở vị trí câu con đầu tiên
                if (!group.has("children")) {
                    group.putArray("children");
                    items.add(group);
                }
                question.remove(List.of("external_key", "part"));
                ((ArrayNode) group.get("children")).add(question);
            }
            return mapper.writeValueAsBytes(root);
        } catch (BusinessException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw invalid("Không đọc được tệp Excel.");
        }
    }

    private static void verifyUncompressedSize(byte[] xlsx) throws IOException {
        Path temp = Files.createTempFile("xlsx-check-", ".xlsx");
        try {
            Files.write(temp, xlsx);
            byte[] buffer = new byte[8192];
            long totalBytes = 0;
            try (ZipFile zip = new ZipFile(temp.toFile())) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (entry.isDirectory()) {
                        continue;
                    }
                    try (InputStream in = zip.getInputStream(entry)) {
                        int read;
                        while ((read = in.read(buffer)) != -1) {
                            totalBytes += read;
                            if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
                                throw invalid("Tệp Excel giải nén vượt quá giới hạn cho phép.");
                            }
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void setInfo(ReadableWorkbook workbook, ObjectNode root) throws IOException {
        Sheet sheet = workbook.findSheet("SetInfo").orElse(null);
        if (sheet == null) {
            return;
        }
        Map<String, String> info = new LinkedHashMap<>();
        try (Stream<Row> rows = sheet.openStream()) {
            int count = 0;
            for (Row row : (Iterable<Row>) rows::iterator) {
                if (++count > MAX_SET_INFO_ROWS) {
                    throw invalid("Sheet SetInfo vượt quá " + MAX_SET_INFO_ROWS + " dòng.");
                }
                String key = cell(row, 0);
                String value = cell(row, 1);
                if (key != null && value != null) {
                    info.put(key, value);
                }
            }
        }
        if (info.containsKey("source_id")) {
            root.put("source_id", info.get("source_id"));
        }
        if (info.containsKey("title")) {
            ObjectNode set = root.putObject("set");
            set.put("title", info.get("title"));
            if (info.containsKey("difficulty")) {
                set.put("difficulty", info.get("difficulty"));
            }
            if (info.containsKey("time_limit_minutes")) {
                set.put("time_limit_minutes", number(info.get("time_limit_minutes")));
            }
        }
    }

    /** Dòng đầu là tên cột; ô trống bị bỏ qua. */
    private static List<Map<String, String>> table(
            ReadableWorkbook workbook, String name, boolean required) throws IOException {
        Sheet sheet = workbook.findSheet(name).orElse(null);
        if (sheet == null) {
            if (required) {
                throw invalid("Thiếu sheet " + name + ".");
            }
            return List.of();
        }
        List<Map<String, String>> result = new ArrayList<>();
        try (Stream<Row> stream = sheet.openStream()) {
            Row headerRow = null;
            int rowCount = 0;
            for (Row row : (Iterable<Row>) stream::iterator) {
                if (++rowCount > MAX_ROWS) {
                    throw invalid("Sheet " + name + " vượt quá " + MAX_ROWS + " dòng.");
                }
                if (headerRow == null) {
                    headerRow = row;
                    continue;
                }
                Map<String, String> values = new LinkedHashMap<>();
                for (int column = 0; column < headerRow.getCellCount(); column++) {
                    String header = cell(headerRow, column);
                    String value = cell(row, column);
                    if (header != null && value != null) {
                        values.put(header, value);
                    }
                }
                if (!values.isEmpty()) {
                    result.add(values);
                }
            }
        }
        return result;
    }

    private static ObjectNode question(ObjectMapper mapper, Map<String, String> row) {
        ObjectNode data = mapper.createObjectNode();
        copy(
                row,
                data,
                "external_key",
                "category",
                "source_id",
                "prompt",
                "correct",
                "speaker",
                "explanation",
                "question_kind",
                "blank_key",
                "insert_sentence",
                "audio",
                "image",
                "image_alt",
                "difficulty");
        if (row.containsKey("topic_ids") || row.containsKey("topic_id")) {
            ArrayNode topicIds = data.putArray("topic_ids");
            String rawTopics =
                    row.containsKey("topic_ids") ? row.get("topic_ids") : row.get("topic_id");
            for (String token : rawTopics.split(",")) {
                String trimmed = token.strip();
                if (!trimmed.isEmpty()) {
                    topicIds.add(trimmed);
                }
            }
        }
        if (row.containsKey("part")) {
            data.put("part", number(row.get("part")));
        }
        if (row.containsKey("audio_seconds")) {
            data.put("audio_seconds", number(row.get("audio_seconds")));
        }
        ArrayNode options = data.putArray("options");
        for (String column : List.of("A", "B", "C", "D")) {
            if (row.containsKey(column)) {
                options.add(row.get(column));
            }
        }
        if (row.containsKey("question_text")) {
            data.putObject("question")
                    .put("speaker", row.getOrDefault("question_speaker", ""))
                    .put("text", row.get("question_text"));
        }
        // Dạng rút gọn nhận ra mục nhập nhờ trường correct, kể cả khi để trống
        if (!data.has("correct")) {
            data.put("correct", "");
        }
        return data;
    }

    private static ObjectNode group(ObjectMapper mapper, Map<String, String> row) {
        ObjectNode data = mapper.createObjectNode();
        copy(row, data, "external_key", "source_id", "title", "audio", "image", "image_alt");
        if (row.containsKey("part")) {
            data.put("part", number(row.get("part")));
        }
        if (row.containsKey("audio_seconds")) {
            data.put("audio_seconds", number(row.get("audio_seconds")));
        }
        if (row.containsKey("transcript")) {
            // Mỗi dòng trong ô: "W-Am: lời thoại"
            ArrayNode transcript = data.putArray("transcript");
            for (String line : row.get("transcript").split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                int colon = line.indexOf(':');
                transcript
                        .addObject()
                        .put("speaker", colon < 0 ? "" : line.substring(0, colon).strip())
                        .put("text", line.substring(colon + 1).strip());
            }
        }
        if (row.containsKey("table")) {
            // Dòng đầu là tiêu đề cột, các ô cách nhau bằng "|"
            ObjectNode table = data.putObject("table");
            ArrayNode headers = table.putArray("headers");
            ArrayNode body = table.putArray("rows");
            boolean first = true;
            for (String line : row.get("table").split("\\R")) {
                if (line.isBlank()) {
                    continue;
                }
                ArrayNode target = first ? headers : body.addArray();
                for (String value : line.split("\\|", -1)) {
                    target.add(value.strip());
                }
                first = false;
            }
        }
        ArrayNode documents = mapper.createArrayNode();
        for (int i = 1; i <= 3; i++) {
            String text = row.get("doc" + i + "_text");
            String image = row.get("doc" + i + "_image");
            if (text == null && image == null) {
                continue;
            }
            ObjectNode document = documents.addObject();
            if (text != null) {
                document.put("text", text);
            }
            if (image != null) {
                document.put("image", image);
            }
            if (row.containsKey("doc" + i + "_image_alt")) {
                document.put("image_alt", row.get("doc" + i + "_image_alt"));
            }
            if (row.containsKey("doc" + i + "_kind")) {
                document.put("kind", row.get("doc" + i + "_kind"));
            }
            if (row.containsKey("doc" + i + "_title")) {
                document.put("title", row.get("doc" + i + "_title"));
            }
        }
        if (!documents.isEmpty()) {
            data.set("documents", documents);
        }
        return data;
    }

    private static void copy(Map<String, String> row, ObjectNode data, String... fields) {
        for (String field : fields) {
            if (row.containsKey(field)) {
                data.put(field, row.get(field));
            }
        }
    }

    private static String cell(Row row, int column) {
        if (column >= row.getCellCount()) {
            return null;
        }
        String text = row.getCellText(column);
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static int number(String value) {
        try {
            return new java.math.BigDecimal(value).intValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw invalid("Giá trị phải là số nguyên: " + value);
        }
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }
}
