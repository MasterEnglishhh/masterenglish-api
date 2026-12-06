package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents.BundleIssue;
import com.masterenglish.api.common.events.ContentEvents.BundleResult;
import com.masterenglish.api.common.events.ContentEvents.ImportReviewAction;
import com.masterenglish.api.common.events.ContentEvents.ImportReviewItem;
import com.masterenglish.api.common.events.ContentEvents.ImportRowIssue;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.entity.ContentSourceLink;
import com.masterenglish.api.modules.content.entity.ImportJob;
import com.masterenglish.api.modules.content.entity.ImportJobRow;
import com.masterenglish.api.modules.content.entity.MediaAsset;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceLinkRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRowRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ImportBatchReviewService {
    private static final TypeReference<Map<String, Object>> ROW_DATA = new TypeReference<>() {};

    private final ImportJobRepository jobs;
    private final ImportJobRowRepository rows;
    private final ContentItemRepository items;
    private final ContentRevisionRepository revisions;
    private final ContentSourceLinkRepository sourceLinks;
    private final ContentSourceRepository sources;
    private final MediaAssetRepository mediaAssets;
    private final ContentSnapshots snapshots;
    private final ObjectMapper mapper;
    private final ContentAuthoringService authoring;
    private final IdentityEvents identity;
    private final TransactionTemplate transaction;

    record RowEnrichment(
            Map<Integer, List<ImportReviewItem>> reviewItems,
            Map<Integer, List<ImportRowIssue>> publishIssues) {}

    private record Member(ImportJobRow row, ContentRevision revision) {
        BundleIssue issue(String message) {
            return new BundleIssue(
                    revision.getContentItemId(),
                    null,
                    "Dòng " + row.getRowNumber() + " · " + row.getExternalKey(),
                    message);
        }
    }

    ImportBatchReviewService(
            ImportJobRepository jobs,
            ImportJobRowRepository rows,
            ContentItemRepository items,
            ContentRevisionRepository revisions,
            ContentSourceLinkRepository sourceLinks,
            ContentSourceRepository sources,
            MediaAssetRepository mediaAssets,
            ContentSnapshots snapshots,
            ObjectMapper mapper,
            ContentAuthoringService authoring,
            IdentityEvents identity,
            TransactionTemplate transaction) {
        this.jobs = jobs;
        this.rows = rows;
        this.items = items;
        this.revisions = revisions;
        this.sourceLinks = sourceLinks;
        this.sources = sources;
        this.mediaAssets = mediaAssets;
        this.snapshots = snapshots;
        this.mapper = mapper;
        this.authoring = authoring;
        this.identity = identity;
        this.transaction = transaction;
    }

    static boolean isReviewable(ImportJob job) {
        return "COMPLETED".equals(job.getStatus()) || "PARTIAL_SUCCESS".equals(job.getStatus());
    }

    RowEnrichment enrichRows(ImportJob job, List<ImportJobRow> pageRows, boolean owner) {
        if (pageRows.isEmpty()) {
            return new RowEnrichment(Map.of(), Map.of());
        }
        Map<UUID, ContentRevision> roots = importedRevisions(pageRows);
        Map<Integer, List<ContentRevision>> revsByRow = batchRowRevisions(job, pageRows, roots);
        Set<UUID> itemIds = new LinkedHashSet<>();
        Set<UUID> revIds = new LinkedHashSet<>();
        Set<UUID> mediaIds = new LinkedHashSet<>();
        Set<UUID> topicIds = new LinkedHashSet<>();
        Map<Integer, JsonNode> validPayloads = new LinkedHashMap<>();

        for (ImportJobRow row : pageRows) {
            List<ContentRevision> rowRevs = revsByRow.get(row.getRowNumber());
            if (rowRevs != null) {
                for (ContentRevision rev : rowRevs) {
                    itemIds.add(rev.getContentItemId());
                    revIds.add(rev.getId());
                    JsonNode snapshotData = snapshots.data(rev.getSnapshot());
                    collectMediaIds(snapshotData, mediaIds);
                    collectTopicIds(snapshotData, topicIds);
                }
            } else if (owner && "VALID".equals(row.getStatus())) {
                JsonNode payload = parseJsonSafely(row.getPayload());
                if (payload != null) {
                    validPayloads.put(row.getRowNumber(), payload);
                    collectMediaIds(payload, mediaIds);
                    collectTopicIds(payload, topicIds);
                }
            }
        }

        Map<UUID, ContentItem> itemMap =
                itemIds.isEmpty()
                        ? Map.of()
                        : items.findAllById(itemIds).stream()
                                .collect(Collectors.toMap(ContentItem::getId, Function.identity()));

        Set<UUID> publishedGrammarTopicIds =
                topicIds.isEmpty()
                        ? Set.of()
                        : items.findAllById(topicIds).stream()
                                .filter(
                                        item ->
                                                "GRAMMAR_TOPIC".equals(item.getContentType())
                                                        && item.getPublishedRevisionId() != null
                                                        && !item.isArchived())
                                .map(ContentItem::getId)
                                .collect(Collectors.toSet());

        Map<UUID, Set<UUID>> sourcesByRev = new HashMap<>();
        if (!revIds.isEmpty()) {
            for (ContentSourceLink link : sourceLinks.findByIdRevisionIdIn(revIds)) {
                sourcesByRev
                        .computeIfAbsent(link.getId().getRevisionId(), ignored -> new HashSet<>())
                        .add(link.getId().getSourceId());
            }
        }

        Map<UUID, String> mediaStatuses =
                mediaIds.isEmpty()
                        ? Map.of()
                        : mediaAssets.findAllById(mediaIds).stream()
                                .collect(
                                        Collectors.toMap(MediaAsset::getId, MediaAsset::getStatus));

        Set<UUID> candidateSourceIds = new LinkedHashSet<>();
        sourcesByRev.values().forEach(candidateSourceIds::addAll);
        validPayloads.values().forEach(payload -> collectSourceIds(payload, candidateSourceIds));

        Set<UUID> availableSources =
                candidateSourceIds.isEmpty()
                        ? Set.of()
                        : sources.findAllById(candidateSourceIds).stream()
                                .filter(ContentSource::availableForPublication)
                                .map(ContentSource::getId)
                                .collect(Collectors.toSet());

        Map<Integer, List<ImportReviewItem>> reviewItemsOut = new LinkedHashMap<>();
        Map<Integer, List<ImportRowIssue>> issuesOut = new LinkedHashMap<>();

        for (ImportJobRow row : pageRows) {
            List<ContentRevision> rowRevs = revsByRow.get(row.getRowNumber());
            if (rowRevs != null) {
                var itemsList = new ArrayList<ImportReviewItem>(rowRevs.size());
                var issueSet = new LinkedHashMap<String, ImportRowIssue>();
                for (ContentRevision rev : rowRevs) {
                    JsonNode data = snapshots.data(rev.getSnapshot());
                    ContentItem item = itemMap.get(rev.getContentItemId());
                    String contentType =
                            item != null ? item.getContentType() : inferContentType(job, data);
                    String title = extractTitle(data, row.getExternalKey());
                    itemsList.add(
                            new ImportReviewItem(
                                    rev.getContentItemId(),
                                    contentType,
                                    title,
                                    rev.getStatus(),
                                    previewData(data)));
                    if (!"PUBLISHED".equals(rev.getStatus())) {
                        boolean hasActiveSource =
                                sourcesByRev.getOrDefault(rev.getId(), Set.of()).stream()
                                        .anyMatch(availableSources::contains);
                        collectPayloadPublishIssues(
                                data,
                                contentType,
                                hasActiveSource,
                                mediaStatuses,
                                publishedGrammarTopicIds,
                                issueSet);
                    }
                }
                reviewItemsOut.put(row.getRowNumber(), itemsList);
                if (!issueSet.isEmpty()) {
                    issuesOut.put(row.getRowNumber(), List.copyOf(issueSet.values()));
                }
            } else {
                JsonNode payload = validPayloads.get(row.getRowNumber());
                if (payload != null) {
                    var issueSet = new LinkedHashMap<String, ImportRowIssue>();
                    boolean hasActiveSource = hasActivePayloadSource(payload, availableSources);
                    String inferred = inferContentType(job, payload);
                    collectPayloadPublishIssues(
                            payload,
                            inferred,
                            hasActiveSource,
                            mediaStatuses,
                            publishedGrammarTopicIds,
                            issueSet);
                    if (!issueSet.isEmpty()) {
                        issuesOut.put(row.getRowNumber(), List.copyOf(issueSet.values()));
                    }
                }
            }
        }

        return new RowEnrichment(reviewItemsOut, issuesOut);
    }

    Map<String, Object> previewData(JsonNode data) {
        return mapper.convertValue(data, ROW_DATA);
    }

    private JsonNode parseJsonSafely(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return mapper.readTree(raw);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String inferContentType(ImportJob job, JsonNode data) {
        if ("VOCABULARY_CSV".equals(job.getImportType())) {
            return "WORD";
        }
        if (data.has("group_type") || "QUESTION_GROUP".equals(data.path("type").asText())) {
            return "QUESTION_GROUP";
        }
        return "QUESTION";
    }

    private static String extractTitle(JsonNode data, String fallback) {
        for (String key : List.of("title", "prompt", "lemma")) {
            String value = data.path(key).asText("").strip();
            if (!value.isEmpty()) {
                return value.length() > 120 ? value.substring(0, 120) + "…" : value;
            }
        }
        return fallback;
    }

    private static void collectSourceIds(JsonNode payload, Set<UUID> out) {
        if (payload.hasNonNull("source_id")) {
            try {
                out.add(UUID.fromString(payload.path("source_id").asText().strip()));
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (payload.path("source_ids").isArray()) {
            for (JsonNode idNode : payload.path("source_ids")) {
                try {
                    out.add(UUID.fromString(idNode.asText().strip()));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private static boolean hasActivePayloadSource(JsonNode payload, Set<UUID> availableSources) {
        if (payload.hasNonNull("source_id")) {
            try {
                if (availableSources.contains(
                        UUID.fromString(payload.path("source_id").asText().strip()))) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (payload.path("source_ids").isArray()) {
            for (JsonNode idNode : payload.path("source_ids")) {
                try {
                    if (availableSources.contains(UUID.fromString(idNode.asText().strip()))) {
                        return true;
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
        return false;
    }

    private static void collectMediaIds(JsonNode data, Set<UUID> out) {
        if (data == null || !data.isObject()) {
            return;
        }
        for (JsonNode mat : data.path("materials")) {
            if (mat.hasNonNull("media_asset_id")) {
                try {
                    out.add(UUID.fromString(mat.path("media_asset_id").asText().strip()));
                } catch (IllegalArgumentException ignored) {
                }
            }
        }
    }

    private static boolean isPart7ReadingImage(JsonNode mat) {
        String role = mat.path("body").path("document_role").asText("");
        if ("READING_DOCUMENT".equals(role)) {
            return true;
        }
        if ("ILLUSTRATION".equals(role)) {
            return false;
        }
        return mat.path("material_key").asText("").startsWith("doc");
    }

    private static boolean hasRichTextInsertAnchor(JsonNode mat) {
        for (JsonNode block : mat.path("body").path("blocks")) {
            for (JsonNode inline : block.path("inlines")) {
                if ("insert".equals(inline.path("type").asText(""))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void collectTopicIds(JsonNode data, Set<UUID> out) {
        if (data == null || !data.isObject() || !data.path("topic_ids").isArray()) {
            return;
        }
        for (JsonNode topicNode : data.path("topic_ids")) {
            try {
                out.add(UUID.fromString(topicNode.asText().strip()));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static void collectPayloadPublishIssues(
            JsonNode data,
            String contentType,
            boolean hasActiveSource,
            Map<UUID, String> mediaStatuses,
            Set<UUID> publishedGrammarTopicIds,
            Map<String, ImportRowIssue> out) {
        if (!hasActiveSource) {
            putIssue(
                    out,
                    "source_id",
                    "Chưa gắn nguồn trích dẫn hợp lệ để xuất bản.",
                    "Chọn nguồn trích dẫn đang hoạt động khi import hoặc mở 'Xem / Sửa bản nháp' để gắn nguồn.");
        }
        if ("WORD".equals(contentType)) {
            return;
        }

        checkMaterialsMediaStatus(data, mediaStatuses, out);

        if ("QUESTION_GROUP".equals(contentType) || data.has("group_type")) {
            String category = data.path("category").asText("");
            int part = data.path("part_number").asInt(0);
            boolean hasAudio = false;
            boolean hasTranscript = false;
            boolean hasTextDoc = false;
            boolean hasPart7ReadingDoc = false;
            boolean hasInsertAnchor = false;
            for (JsonNode mat : data.path("materials")) {
                String matType = mat.path("material_type").asText("");
                if ("AUDIO".equals(matType)) {
                    hasAudio = true;
                } else if ("TRANSCRIPT".equals(matType)) {
                    hasTranscript = true;
                } else if ("RICH_TEXT".equals(matType) || "TEXT".equals(matType)) {
                    hasTextDoc = true;
                    hasPart7ReadingDoc = true;
                    if (hasRichTextInsertAnchor(mat)) {
                        hasInsertAnchor = true;
                    }
                } else if ("TABLE".equals(matType) || "CHAT".equals(matType)) {
                    hasPart7ReadingDoc = true;
                } else if ("IMAGE".equals(matType) && isPart7ReadingImage(mat)) {
                    hasPart7ReadingDoc = true;
                }
            }
            if ("TOEIC".equals(category)) {
                if ((part == 3 || part == 4) && !hasAudio) {
                    putIssue(
                            out,
                            "materials",
                            "TOEIC Part " + part + " thiếu tệp AUDIO.",
                            "Tải lên file audio ở Thư viện Media rồi đính kèm vào nhóm.");
                }
                if ((part == 3 || part == 4) && !hasTranscript) {
                    putIssue(
                            out,
                            "materials",
                            "TOEIC Part " + part + " thiếu TRANSCRIPT để xuất bản.",
                            "Bổ sung transcript hội thoại cho nhóm câu hỏi nghe.");
                }
                if (part == 6 && !hasTextDoc) {
                    putIssue(
                            out,
                            "materials",
                            "TOEIC Part 6 thiếu đoạn văn đọc hiểu.",
                            "Thêm ít nhất 1 đoạn văn (RICH_TEXT/TEXT) chứa 4 chỗ trống b1..b4.");
                }
                if (part == 7 && !hasPart7ReadingDoc) {
                    putIssue(
                            out,
                            "materials",
                            "TOEIC Part 7 thiếu văn bản hoặc ảnh tài liệu đọc hiểu.",
                            "Thêm ít nhất 1 văn bản (RICH_TEXT/TABLE/CHAT) hoặc ảnh tài liệu đọc (document_role=READING_DOCUMENT).");
                }
            }
            for (JsonNode child : data.path("children")) {
                if ("INSERTION_POSITION".equals(child.path("question_kind").asText(""))
                        && !hasInsertAnchor) {
                    putIssue(
                            out,
                            "materials",
                            "Câu chèn vị trí (INSERTION_POSITION) bắt buộc phải có văn bản chứa vị trí [1]..[4].",
                            "Chuyển tài liệu đọc từ ảnh thuần sang văn bản có [1]..[4] hoặc bỏ loại câu INSERTION_POSITION.");
                }
                if ((child.has("options") || child.has("prompt"))
                        && child.path("explanation").asText("").isBlank()) {
                    putIssue(
                            out,
                            "explanation",
                            "Có câu hỏi con đang thiếu giải thích đáp án (explanation).",
                            "Bổ sung explanation cho từng câu hỏi con trước khi xuất bản.");
                    break;
                }
            }
            return;
        }

        if (data.path("explanation").asText("").isBlank()) {
            putIssue(
                    out,
                    "explanation",
                    "Thiếu giải thích đáp án (explanation) để xuất bản.",
                    "Mở 'Xem / Sửa bản nháp' hoặc điền explanation trong file import.");
        }
        if ("GRAMMAR".equals(data.path("category").asText(""))) {
            JsonNode topicsNode = data.path("topic_ids");
            if (!topicsNode.isArray() || topicsNode.isEmpty()) {
                putIssue(
                        out,
                        "topic_ids",
                        "Câu hỏi Ngữ pháp cần ít nhất 1 chủ điểm đã xuất bản (topic_ids).",
                        "Chọn Chủ điểm mặc định khi import hoặc mở 'Xem / Sửa bản nháp' để gắn chủ"
                                + " điểm trước khi xuất bản.");
            } else {
                for (JsonNode topicNode : topicsNode) {
                    String raw = topicNode.asText("").strip();
                    try {
                        UUID topicId = UUID.fromString(raw);
                        if (!publishedGrammarTopicIds.contains(topicId)) {
                            putIssue(
                                    out,
                                    "topic_ids",
                                    "Chủ điểm ngữ pháp chưa xuất bản hoặc không tồn tại: "
                                            + topicId,
                                    "Xuất bản chủ điểm này trước hoặc chọn lại chủ điểm đã xuất"
                                            + " bản ở bản nháp.");
                        }
                    } catch (IllegalArgumentException ex) {
                        putIssue(
                                out,
                                "topic_ids",
                                "topic_ids chứa UUID không hợp lệ: " + raw,
                                "Sửa lại UUID chủ điểm hợp lệ ở bản nháp hoặc file import.");
                    }
                }
            }
        }
    }

    private static void checkMaterialsMediaStatus(
            JsonNode data, Map<UUID, String> mediaStatuses, Map<String, ImportRowIssue> out) {
        for (JsonNode mat : data.path("materials")) {
            if (!mat.hasNonNull("media_asset_id")) {
                continue;
            }
            String rawId = mat.path("media_asset_id").asText().strip();
            try {
                UUID mediaId = UUID.fromString(rawId);
                String status = mediaStatuses.get(mediaId);
                if (!"READY".equals(status)) {
                    putIssue(
                            out,
                            "materials",
                            "Tài nguyên media "
                                    + mediaId
                                    + " chưa sẵn sàng (trạng thái: "
                                    + (status != null ? status : "KHÔNG TỒN TẠI")
                                    + ").",
                            "Kiểm tra lại tài nguyên trong Thư viện Media hoặc thay thế ở bản nháp.");
                }
            } catch (IllegalArgumentException ex) {
                putIssue(
                        out,
                        "materials",
                        "media_asset_id không đúng định dạng UUID: " + rawId,
                        "Chọn lại media hợp lệ từ Thư viện Media.");
            }
        }
    }

    private static void putIssue(
            Map<String, ImportRowIssue> out, String field, String message, String hint) {
        out.putIfAbsent(field + ":" + message, new ImportRowIssue(field, message, hint));
    }

    Map<UUID, ContentRevision> importedRevisions(Collection<ImportJobRow> batch) {
        List<UUID> ids =
                batch.stream()
                        .filter(
                                r ->
                                        "SUCCESS".equals(r.getStatus())
                                                && r.getResultContentItemId() != null)
                        .map(ImportJobRow::getResultContentItemId)
                        .toList();
        // Bản đầu tiên thuộc đợt import. Các bản biên tập tạo sau có vòng duyệt riêng.
        return ids.isEmpty()
                ? Map.of()
                : revisions.findByContentItemIdInAndVersionNo(ids, 1).stream()
                        .collect(
                                Collectors.toMap(
                                        ContentRevision::getContentItemId, Function.identity()));
    }

    BundleResult review(UUID jobId, UUID actorId, ImportReviewAction action) {
        identity.verifyContentAdmin(actorId);
        return transaction.execute(
                status -> {
                    ImportJob job =
                            jobs.findByIdForUpdate(jobId)
                                    .orElseThrow(
                                            () ->
                                                    new BusinessException(
                                                            ErrorCode.RESOURCE_NOT_FOUND,
                                                            "Không tìm thấy đợt import."));
                    boolean owner = job.getCreatedBy().equals(actorId);
                    if (!isReviewable(job)) {
                        throw new BusinessException(
                                owner ? ErrorCode.CONFLICT : ErrorCode.RESOURCE_NOT_FOUND,
                                owner
                                        ? "Hãy xác nhận import trước khi gửi duyệt."
                                        : "Không tìm thấy đợt import.");
                    }
                    boolean submit = action == ImportReviewAction.SUBMIT;
                    if (submit && !owner && !identity.isSystemAdmin(actorId)) {
                        throw new BusinessException(
                                ErrorCode.ACCESS_DENIED,
                                "Chỉ người import hoặc System Admin có thể gửi duyệt đợt này.");
                    }

                    Map<UUID, Member> members = membersFor(job);
                    if (action == ImportReviewAction.PUBLISH) {
                        List<BundleIssue> issues =
                                members.values().stream()
                                        .filter(
                                                m ->
                                                        !Set.of("APPROVED", "PUBLISHED")
                                                                .contains(m.revision().getStatus()))
                                        .map(
                                                m ->
                                                        m.issue(
                                                                "Nội dung phải được duyệt trước khi xuất bản cả đợt."))
                                        .toList();
                        if (!issues.isEmpty()) {
                            return new BundleResult(false, 0, issues);
                        }
                    }
                    String target =
                            switch (action) {
                                case SUBMIT -> "DRAFT";
                                case APPROVE -> "IN_REVIEW";
                                case PUBLISH -> "APPROVED";
                            };
                    List<Member> pending =
                            members.values().stream()
                                    .filter(m -> target.equals(m.revision().getStatus()))
                                    .toList();
                    if (action == ImportReviewAction.PUBLISH) {
                        // Câu con có thể trỏ về nhóm hoặc được xuất bản cùng nhóm dạng cũ.
                        pending =
                                pending.stream()
                                        .sorted(
                                                Comparator.comparing(
                                                        m ->
                                                                !snapshots
                                                                        .data(
                                                                                m.revision()
                                                                                        .getSnapshot())
                                                                        .has("group_type")))
                                        .toList();
                        Set<UUID> batchItemIds =
                                members.values().stream()
                                        .map(m -> m.revision().getContentItemId())
                                        .collect(Collectors.toSet());
                        List<BundleIssue> validationIssues = new ArrayList<>();
                        for (Member member : pending) {
                            JsonNode data = snapshots.data(member.revision().getSnapshot());
                            if (referencesBatchGroup(data, batchItemIds)) {
                                continue;
                            }
                            var validation = authoring.validateRevision(member.revision().getId());
                            if (!validation.valid()) {
                                String summary =
                                        validation.errors().stream()
                                                .map(err -> err.message())
                                                .collect(Collectors.joining("; "));
                                validationIssues.add(member.issue(summary));
                            }
                        }
                        if (!validationIssues.isEmpty()) {
                            return new BundleResult(false, 0, validationIssues);
                        }
                    }
                    for (Member member : pending) {
                        try {
                            applyAction(
                                    member.revision(), actorId, jobId, action, members.keySet());
                        } catch (BusinessException ex) {
                            status.setRollbackOnly();
                            return new BundleResult(
                                    false, 0, List.of(member.issue(ex.getMessage())));
                        }
                    }
                    return new BundleResult(true, pending.size(), List.of());
                });
    }

    private static boolean referencesBatchGroup(JsonNode data, Set<UUID> batchItemIds) {
        String rawGroupId = data.path("group").path("group_id").asText("").strip();
        if (rawGroupId.isEmpty()) {
            return false;
        }
        try {
            return batchItemIds.contains(UUID.fromString(rawGroupId));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private Map<UUID, Member> membersFor(ImportJob job) {
        List<ImportJobRow> batch = rows.findByJobIdOrderByRowNumberAsc(job.getId());
        Map<UUID, ContentRevision> roots = importedRevisions(batch);
        List<ImportJobRow> successRows =
                batch.stream()
                        .filter(
                                row ->
                                        row.getResultContentItemId() != null
                                                && "SUCCESS".equals(row.getStatus()))
                        .toList();
        Map<Integer, List<ContentRevision>> revsByRow = batchRowRevisions(job, successRows, roots);
        Map<UUID, Member> members = new LinkedHashMap<>();
        for (ImportJobRow row : successRows) {
            for (ContentRevision revision : revsByRow.getOrDefault(row.getRowNumber(), List.of())) {
                members.putIfAbsent(revision.getId(), new Member(row, revision));
            }
        }
        return members;
    }

    private void applyAction(
            ContentRevision revision,
            UUID actorId,
            UUID jobId,
            ImportReviewAction action,
            Set<UUID> batchRevisionIds) {
        switch (action) {
            case SUBMIT -> authoring.submitForReview(revision.getId(), actorId);
            case APPROVE ->
                    authoring.approve(revision.getId(), actorId, "Duyệt đợt import " + jobId);
            case PUBLISH -> {
                if (!"PUBLISHED".equals(revision.getStatus())) {
                    authoring.publishInImportBatch(revision.getId(), actorId, batchRevisionIds);
                }
            }
        }
    }

    private Map<Integer, List<ContentRevision>> batchRowRevisions(
            ImportJob job, List<ImportJobRow> targetRows, Map<UUID, ContentRevision> roots) {
        Map<Integer, List<ContentRevision>> out = new LinkedHashMap<>();
        Map<Integer, Set<UUID>> directChildrenByRow = new LinkedHashMap<>();
        Map<Integer, String> groupIdByRow = new LinkedHashMap<>();
        Set<String> groupIds = new LinkedHashSet<>();
        Set<UUID> allChildIds = new LinkedHashSet<>();

        for (ImportJobRow row : targetRows) {
            UUID itemId = row.getResultContentItemId();
            if (itemId == null) {
                continue;
            }
            ContentRevision root = roots.get(itemId);
            if (root == null) {
                out.put(row.getRowNumber(), List.of());
                continue;
            }
            JsonNode data = snapshots.data(root.getSnapshot());
            if (!data.has("group_type")) {
                out.put(row.getRowNumber(), List.of(root));
                continue;
            }
            Set<UUID> children = new LinkedHashSet<>();
            data.path("children")
                    .forEach(
                            child -> {
                                if (child.hasNonNull("question_id")) {
                                    children.add(
                                            UUID.fromString(child.path("question_id").asText()));
                                }
                            });
            allChildIds.addAll(children);
            directChildrenByRow.put(row.getRowNumber(), children);
            String groupId = root.getContentItemId().toString();
            groupIdByRow.put(row.getRowNumber(), groupId);
            groupIds.add(groupId);
        }

        if (groupIdByRow.isEmpty()) {
            return out;
        }

        Map<String, Set<UUID>> namedByGroup = new HashMap<>();
        for (ContentRevisionRepository.GroupQuestionProjection match :
                revisions.findQuestionIdsNamingGroups(groupIds)) {
            if (match.getGroupId() != null && match.getQuestionId() != null) {
                namedByGroup
                        .computeIfAbsent(match.getGroupId(), ignored -> new LinkedHashSet<>())
                        .add(match.getQuestionId());
                allChildIds.add(match.getQuestionId());
            }
        }

        Map<UUID, ContentRevision> childRevByItemId =
                allChildIds.isEmpty()
                        ? Map.of()
                        : revisions.findByContentItemIdInAndVersionNo(allChildIds, 1).stream()
                                .collect(
                                        Collectors.toMap(
                                                ContentRevision::getContentItemId,
                                                Function.identity(),
                                                (left, right) -> left));

        for (ImportJobRow row : targetRows) {
            String groupId = groupIdByRow.get(row.getRowNumber());
            if (groupId == null) {
                continue;
            }
            ContentRevision root = roots.get(row.getResultContentItemId());
            var result = new ArrayList<ContentRevision>();
            result.add(root);
            Set<UUID> rowChildIds =
                    new LinkedHashSet<>(directChildrenByRow.get(row.getRowNumber()));
            rowChildIds.addAll(namedByGroup.getOrDefault(groupId, Set.of()));
            for (UUID childItemId : rowChildIds) {
                ContentRevision child = childRevByItemId.get(childItemId);
                if (child != null
                        && job.getCreatedBy().equals(child.getCreatedBy())
                        && !child.getCreatedAt().isBefore(job.getCreatedAt())
                        && !child.getCreatedAt().isAfter(row.getProcessedAt())
                        && child.getChangeSummary() != null
                        && child.getChangeSummary().startsWith("Imported group child ")) {
                    result.add(child);
                }
            }
            out.put(row.getRowNumber(), result);
        }
        return out;
    }
}
