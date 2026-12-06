package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.dto.response.ContentItemResponse;
import com.masterenglish.api.modules.content.entity.ImportJob;
import com.masterenglish.api.modules.content.entity.ImportJobRow;
import com.masterenglish.api.modules.content.entity.StorageAllocation;
import com.masterenglish.api.modules.content.repository.ImportJobRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRowRepository;
import com.masterenglish.api.modules.content.repository.StorageAllocationRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class ImportJobTxService {

    private final ImportJobRepository jobRepository;
    private final ImportJobRowRepository rowRepository;
    private final StorageAllocationRepository allocationRepository;
    private final ContentAuthoringService authoringService;
    private final IdentityEvents identityEvents;
    private final ObjectMapper mapper;

    public ImportJobTxService(
            ImportJobRepository jobRepository,
            ImportJobRowRepository rowRepository,
            StorageAllocationRepository allocationRepository,
            ContentAuthoringService authoringService,
            IdentityEvents identityEvents,
            ObjectMapper mapper) {
        this.jobRepository = jobRepository;
        this.rowRepository = rowRepository;
        this.allocationRepository = allocationRepository;
        this.authoringService = authoringService;
        this.identityEvents = identityEvents;
        this.mapper = mapper;
    }

    @Transactional
    public ImportJob createJobWithRows(
            ImportJob job, List<ImportJobRow> rows, StorageAllocation allocation) {
        ImportJob savedJob = jobRepository.save(job);
        rowRepository.saveAll(rows);
        allocationRepository.save(allocation);
        return savedJob;
    }

    @Transactional
    public ImportJob finishUpload(UUID jobId, UUID actorId) {
        ImportJob job = jobRepository.findByIdForUpdate(jobId).orElseThrow();
        identityEvents.verifyContentAdmin(actorId);
        if (!job.getCreatedBy().equals(actorId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Import job not found.");
        }
        if ("UPLOADING".equals(job.getStatus())) {
            Instant now = Instant.now();
            if (!now.isBefore(job.getUploadExpiresAt())) {
                throw new BusinessException(ErrorCode.CONFLICT, "Import upload expired.");
            }
            int valid = (int) rowRepository.countByJobIdAndStatus(jobId, "VALID");
            int invalid = (int) rowRepository.countByJobIdAndStatus(jobId, "INVALID");
            if (valid > 0) {
                job.markReady(valid + invalid, invalid, now);
            } else {
                job.markFailed("ALL_ROWS_INVALID", now);
            }
        }
        return job;
    }

    @Transactional
    public ImportJob claimForConfirm(UUID jobId, UUID actorId) {
        ImportJob job =
                jobRepository
                        .findByIdForUpdate(jobId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Import job not found: " + jobId));

        if (!job.getCreatedBy().equals(actorId)) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Import job not found: " + jobId);
        }

        if ("COMPLETED".equals(job.getStatus())
                || "PARTIAL_SUCCESS".equals(job.getStatus())
                || "FAILED".equals(job.getStatus())) {
            return job;
        }

        if ("PROCESSING".equals(job.getStatus())) {
            Instant now = Instant.now();
            if (job.getLeaseUntil() != null && job.getLeaseUntil().isAfter(now)) {
                throw new BusinessException(
                        ErrorCode.CONFLICT,
                        "Import job is currently being processed by another worker.");
            }
        }

        if (!"READY".equals(job.getStatus()) && !"PROCESSING".equals(job.getStatus())) {
            throw new BusinessException(
                    ErrorCode.CONFLICT,
                    "Import job is not ready for confirmation: " + job.getStatus());
        }

        Instant now = Instant.now();
        UUID claimToken = UUID.randomUUID();
        Instant leaseUntil = now.plusSeconds(300);
        job.startProcessing(now, claimToken, leaseUntil);
        return jobRepository.save(job);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean processWordRow(
            UUID jobId,
            UUID claimToken,
            int rowNumber,
            UUID actorId,
            String namespace,
            String externalKey,
            String payloadJson,
            UUID sourceId) {
        lockActiveClaim(jobId, claimToken);
        identityEvents.verifyContentAdmin(actorId);

        ImportJobRow row =
                rowRepository
                        .findByJobIdAndRowNumber(jobId, rowNumber)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Row not found: " + jobId + ", " + rowNumber));

        if ("SUCCESS".equals(row.getStatus())) {
            return true;
        }

        ContentItemResponse item =
                authoringService.createItemWithDraft(
                        UUID.randomUUID(),
                        "WORD",
                        actorId,
                        namespace,
                        externalKey,
                        payloadJson,
                        "Imported from CSV row " + rowNumber,
                        sourceId != null ? List.of(sourceId) : List.of());

        row.markSuccess(item.getId(), null, Instant.now());
        rowRepository.save(row);
        return true;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean processQuestionBankRow(
            UUID jobId,
            UUID claimToken,
            int rowNumber,
            UUID actorId,
            String namespace,
            String externalKey,
            String payloadJson,
            UUID sourceId) {
        lockActiveClaim(jobId, claimToken);
        identityEvents.verifyContentAdmin(actorId);

        ImportJobRow row =
                rowRepository
                        .findByJobIdAndRowNumber(jobId, rowNumber)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Row not found: " + jobId + ", " + rowNumber));

        if ("SUCCESS".equals(row.getStatus())) {
            return true;
        }

        try {
            JsonNode itemNode = mapper.readTree(payloadJson);
            String type = itemNode.hasNonNull("type") ? itemNode.path("type").asText() : null;
            if (type == null) {
                if (itemNode.has("children") || itemNode.has("group_type")) {
                    type = "QUESTION_GROUP";
                } else {
                    type = "QUESTION";
                }
            }

            if ("QUESTION".equals(type)) {
                ObjectNode cleanData = (ObjectNode) itemNode.deepCopy();
                cleanData.remove("type");
                cleanData.remove("external_key");
                cleanData.remove("source_id");

                ContentItemResponse item =
                        authoringService.createItemWithDraft(
                                UUID.randomUUID(),
                                "QUESTION",
                                actorId,
                                namespace,
                                externalKey,
                                cleanData.toString(),
                                "Imported Question from JSON row " + rowNumber,
                                sourceId != null ? List.of(sourceId) : List.of());

                row.markSuccess(item.getId(), null, Instant.now());
                rowRepository.save(row);
                return true;
            } else {
                // QUESTION_GROUP
                ObjectNode cleanGroupData = (ObjectNode) itemNode.deepCopy();
                cleanGroupData.remove("type");
                cleanGroupData.remove("external_key");
                cleanGroupData.remove("source_id");

                // Học liệu dạng material_key: nhóm tạo trước, câu con trỏ về nhóm bằng "group".
                // Nhờ vậy câu con giữ được question_kind, refs và blank_key khi xuất bản.
                // Dạng cũ (usage_role) vẫn giữ danh sách children trong nhóm.
                if (cleanGroupData.path("materials").path(0).has("material_key")
                        && cleanGroupData.path("children").isArray()) {
                    ArrayNode inlineChildren = (ArrayNode) cleanGroupData.remove("children");
                    UUID groupId = UUID.randomUUID();
                    authoringService.createItemWithDraft(
                            groupId,
                            "QUESTION_GROUP",
                            actorId,
                            namespace,
                            externalKey,
                            cleanGroupData.toString(),
                            "Imported Question Group from JSON row " + rowNumber,
                            sourceId != null ? List.of(sourceId) : List.of());
                    for (int i = 0; i < inlineChildren.size(); i++) {
                        createGroupChild(
                                (ObjectNode) inlineChildren.get(i),
                                groupId,
                                i + 1,
                                actorId,
                                namespace,
                                externalKey,
                                sourceId);
                    }
                    row.markSuccess(groupId, null, Instant.now());
                    rowRepository.save(row);
                    return true;
                }

                if (cleanGroupData.has("children") && cleanGroupData.path("children").isArray()) {
                    ArrayNode childrenArr = (ArrayNode) cleanGroupData.path("children");
                    for (int i = 0; i < childrenArr.size(); i++) {
                        JsonNode child = childrenArr.get(i);
                        if (child.hasNonNull("prompt")) {
                            // Inline child question
                            String childExtKey =
                                    child.hasNonNull("external_key")
                                            ? child.path("external_key").asText()
                                            : externalKey + "#" + (i + 1);

                            ObjectNode childClean = (ObjectNode) child.deepCopy();
                            childClean.remove("external_key");
                            UUID childSourceId = sourceId;
                            if (childClean.hasNonNull("source_id")) {
                                try {
                                    childSourceId =
                                            UUID.fromString(childClean.path("source_id").asText());
                                } catch (Exception ignored) {
                                }
                            }
                            childClean.remove("source_id");

                            ContentItemResponse childItem =
                                    authoringService.createItemWithDraft(
                                            UUID.randomUUID(),
                                            "QUESTION",
                                            actorId,
                                            namespace,
                                            childExtKey,
                                            childClean.toString(),
                                            "Imported group child " + childExtKey,
                                            childSourceId != null
                                                    ? List.of(childSourceId)
                                                    : List.of());

                            ObjectNode updatedChildRef = mapper.createObjectNode();
                            updatedChildRef.put("question_id", childItem.getId().toString());
                            updatedChildRef.put(
                                    "position",
                                    child.hasNonNull("position")
                                            ? child.path("position").asInt()
                                            : i + 1);
                            if (child.hasNonNull("blank_key")) {
                                updatedChildRef.put("blank_key", child.path("blank_key").asText());
                            }
                            childrenArr.set(i, updatedChildRef);
                        }
                    }
                }

                ContentItemResponse groupItem =
                        authoringService.createItemWithDraft(
                                UUID.randomUUID(),
                                "QUESTION_GROUP",
                                actorId,
                                namespace,
                                externalKey,
                                cleanGroupData.toString(),
                                "Imported Question Group from JSON row " + rowNumber,
                                sourceId != null ? List.of(sourceId) : List.of());

                row.markSuccess(groupItem.getId(), null, Instant.now());
                rowRepository.save(row);
                return true;
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("Row {} execution failed with {}", rowNumber, e.getClass().getSimpleName());
            throw new BusinessException(
                    ErrorCode.INTERNAL_ERROR, "Row processing failed due to an internal error.");
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void createImportedSet(
            UUID jobId,
            UUID claimToken,
            UUID actorId,
            String namespace,
            JsonNode root,
            List<ImportJobRow> rows) {
        lockActiveClaim(jobId, claimToken);
        identityEvents.verifyContentAdmin(actorId);

        JsonNode set = root.path("set");
        ObjectNode data = mapper.createObjectNode();
        data.put("title", set.path("title").asText().strip());
        data.put("difficulty", set.path("difficulty").asText("MEDIUM"));
        data.put("selection_mode", "FIXED");
        data.putObject("selection_config");
        if (set.hasNonNull("time_limit_minutes")) {
            data.put("time_limit_seconds", set.path("time_limit_minutes").asInt() * 60);
        }
        ArrayNode items = data.putArray("items");
        for (ImportJobRow row : rows) {
            try {
                JsonNode payload = mapper.readTree(row.getPayload());
                data.put("category", payload.path("category").asText());
                boolean group =
                        payload.has("children")
                                || "QUESTION_GROUP".equals(payload.path("type").asText());
                items.addObject()
                        .put("position", items.size())
                        .put(
                                group ? "group_id" : "question_id",
                                row.getResultContentItemId().toString());
            } catch (java.io.IOException ex) {
                throw new BusinessException(
                        ErrorCode.INTERNAL_ERROR, "Stored import row is unreadable.");
            }
        }
        String sourceId =
                set.hasNonNull("source_id")
                        ? set.path("source_id").asText()
                        : root.path("source_id").asText();
        authoringService.createItemWithDraft(
                UUID.randomUUID(),
                "PRACTICE_SET",
                actorId,
                namespace,
                set.path("external_key").asText("set"),
                data.toString(),
                "Imported Practice Set",
                List.of(UUID.fromString(sourceId.strip())));
    }

    private void createGroupChild(
            ObjectNode child,
            UUID groupId,
            int position,
            UUID actorId,
            String namespace,
            String groupExternalKey,
            UUID groupSourceId) {
        ObjectNode data = child.deepCopy();
        String externalKey =
                data.hasNonNull("external_key")
                        ? data.path("external_key").asText()
                        : groupExternalKey + "#" + position;
        UUID sourceId =
                data.hasNonNull("source_id")
                        ? UUID.fromString(data.path("source_id").asText())
                        : groupSourceId;
        data.remove(List.of("external_key", "source_id", "position"));
        data.putObject("group").put("group_id", groupId.toString()).put("group_position", position);
        authoringService.createItemWithDraft(
                UUID.randomUUID(),
                "QUESTION",
                actorId,
                namespace,
                externalKey,
                data.toString(),
                "Imported group child " + externalKey,
                sourceId != null ? List.of(sourceId) : List.of());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markRowFailed(UUID jobId, UUID claimToken, int rowNumber, String errorsJson) {
        ImportJob job = lockActiveClaim(jobId, claimToken);
        identityEvents.verifyContentAdmin(job.getCreatedBy());
        ImportJobRow row = rowRepository.findByJobIdAndRowNumber(jobId, rowNumber).orElse(null);
        if (row != null && !"SUCCESS".equals(row.getStatus())) {
            row.markFailed(errorsJson, Instant.now());
            rowRepository.save(row);
        }
    }

    @Transactional
    public ImportJob finalizeJob(
            UUID jobId,
            UUID claimToken,
            int ignoredSuccess,
            int ignoredFailed,
            int ignoredSkipped) {
        ImportJob job = lockActiveClaim(jobId, claimToken);
        identityEvents.verifyContentAdmin(job.getCreatedBy());
        int success = (int) rowRepository.countByJobIdAndStatus(jobId, "SUCCESS");
        int failed =
                (int)
                        (rowRepository.countByJobIdAndStatus(jobId, "FAILED")
                                + rowRepository.countByJobIdAndStatus(jobId, "INVALID"));
        int skipped = (int) rowRepository.countByJobIdAndStatus(jobId, "SKIPPED");
        job.finishProcessing(success, failed, skipped, Instant.now());
        // Retain TEMP quota until cleanup confirms the input object was deleted.
        return jobRepository.save(job);
    }

    private ImportJob lockActiveClaim(UUID jobId, UUID claimToken) {
        ImportJob job =
                jobRepository
                        .findByIdForUpdate(jobId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "Job not found"));

        Instant now = Instant.now();
        if (!"PROCESSING".equals(job.getStatus())
                || claimToken == null
                || !Objects.equals(job.getClaimToken(), claimToken)
                || job.getLeaseUntil() == null
                || !job.getLeaseUntil().isAfter(now)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "Import job claim is no longer active.");
        }
        if (job.getLeaseUntil().isBefore(now.plusSeconds(120))) {
            job.renewLease(now.plusSeconds(300), now);
        }
        return job;
    }
}
