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
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ImportJob;
import com.masterenglish.api.modules.content.entity.ImportJobRow;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRowRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    private final ContentRevisionRepository revisions;
    private final ContentSnapshots snapshots;
    private final ObjectMapper mapper;
    private final ContentAuthoringService authoring;
    private final IdentityEvents identity;
    private final TransactionTemplate transaction;

    ImportBatchReviewService(
            ImportJobRepository jobs,
            ImportJobRowRepository rows,
            ContentRevisionRepository revisions,
            ContentSnapshots snapshots,
            ObjectMapper mapper,
            ContentAuthoringService authoring,
            IdentityEvents identity,
            TransactionTemplate transaction) {
        this.jobs = jobs;
        this.rows = rows;
        this.revisions = revisions;
        this.snapshots = snapshots;
        this.mapper = mapper;
        this.authoring = authoring;
        this.identity = identity;
        this.transaction = transaction;
    }

    static boolean isReviewable(ImportJob job) {
        return "COMPLETED".equals(job.getStatus()) || "PARTIAL_SUCCESS".equals(job.getStatus());
    }

    List<ImportReviewItem> preview(ImportJob job, ImportJobRow row, ContentRevision root) {
        return rowRevisions(job, row, root).stream()
                .map(
                        r ->
                                new ImportReviewItem(
                                        r.getContentItemId(),
                                        r.getStatus(),
                                        previewData(snapshots.data(r.getSnapshot()))))
                .toList();
    }

    Map<String, Object> previewData(JsonNode data) {
        return mapper.convertValue(data, ROW_DATA);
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

                    List<ImportJobRow> batch = rows.findByJobIdOrderByRowNumberAsc(jobId);
                    Map<UUID, ContentRevision> roots = importedRevisions(batch);
                    String target = submit ? "DRAFT" : "IN_REVIEW";
                    int processed = 0;
                    for (ImportJobRow row : batch) {
                        if (!"SUCCESS".equals(row.getStatus())
                                || row.getResultContentItemId() == null) {
                            continue;
                        }
                        for (ContentRevision revision :
                                rowRevisions(job, row, roots.get(row.getResultContentItemId()))) {
                            if (!target.equals(revision.getStatus())) {
                                continue;
                            }
                            try {
                                if (submit) {
                                    authoring.submitForReview(revision.getId(), actorId);
                                } else {
                                    authoring.approve(
                                            revision.getId(), actorId, "Duyệt đợt import " + jobId);
                                }
                                processed++;
                            } catch (BusinessException ex) {
                                status.setRollbackOnly();
                                return new BundleResult(
                                        false,
                                        0,
                                        List.of(
                                                new BundleIssue(
                                                        revision.getContentItemId(),
                                                        null,
                                                        "Dòng "
                                                                + row.getRowNumber()
                                                                + " · "
                                                                + row.getExternalKey(),
                                                        ex.getMessage())));
                            }
                        }
                    }
                    return new BundleResult(true, processed, List.of());
                });
    }

    private List<ContentRevision> rowRevisions(
            ImportJob job, ImportJobRow row, ContentRevision root) {
        if (root == null) {
            return List.of();
        }
        JsonNode data = snapshots.data(root.getSnapshot());
        if (!data.has("group_type")) {
            return List.of(root);
        }
        var result = new ArrayList<ContentRevision>();
        result.add(root);
        var children = new LinkedHashSet<UUID>();
        data.path("children")
                .forEach(
                        child -> {
                            if (child.hasNonNull("question_id")) {
                                children.add(UUID.fromString(child.path("question_id").asText()));
                            }
                        });
        children.addAll(revisions.findQuestionIdsNamingGroup(root.getContentItemId().toString()));
        if (!children.isEmpty()) {
            revisions.findByContentItemIdInAndVersionNo(children, 1).stream()
                    .filter(
                            child ->
                                    job.getCreatedBy().equals(child.getCreatedBy())
                                            && !child.getCreatedAt().isBefore(job.getCreatedAt())
                                            && !child.getCreatedAt().isAfter(row.getProcessedAt())
                                            && child.getChangeSummary() != null
                                            && child.getChangeSummary()
                                                    .startsWith("Imported group child "))
                    .forEach(result::add);
        }
        return result;
    }
}
