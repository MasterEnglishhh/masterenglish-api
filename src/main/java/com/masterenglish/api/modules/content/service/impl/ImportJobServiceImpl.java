package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.storage.MediaStorage;
import com.masterenglish.api.common.validation.NoHtmlValidator;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.entity.ImportJob;
import com.masterenglish.api.modules.content.entity.ImportJobRow;
import com.masterenglish.api.modules.content.entity.StorageAllocation;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRepository;
import com.masterenglish.api.modules.content.repository.ImportJobRowRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.service.ImportJobService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class ImportJobServiceImpl implements ImportJobService {

    private static final long MAX_FILE_SIZE = 5 * 1024 * 1024; // 5 MiB
    private static final UUID TEMP_POOL_ID =
            UUID.fromString("20000000-0000-0000-0000-000000000002");
    private static final Pattern NAMESPACE_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,120}$");

    private final ImportJobRepository jobRepository;
    private final ImportJobRowRepository rowRepository;
    private final ContentItemRepository contentItemRepository;
    private final ContentSourceRepository sourceRepository;
    private final ImportJobTxService txService;
    private final WordCsvParser csvParser;
    private final QuestionBankJsonParser jsonParser;
    private final IdentityEvents identity;
    private final ObjectMapper mapper;
    private final MediaStorage mediaStorage;
    private final MediaAssetRepository mediaAssetRepository;
    private final ImportBatchReviewService importReview;

    @Autowired
    public ImportJobServiceImpl(
            ImportJobRepository jobRepository,
            ImportJobRowRepository rowRepository,
            ContentItemRepository contentItemRepository,
            ContentSourceRepository sourceRepository,
            ImportJobTxService txService,
            WordCsvParser csvParser,
            QuestionBankJsonParser jsonParser,
            IdentityEvents identity,
            ObjectMapper mapper,
            MediaStorage mediaStorage,
            MediaAssetRepository mediaAssetRepository,
            ImportBatchReviewService importReview) {
        this.jobRepository = jobRepository;
        this.rowRepository = rowRepository;
        this.contentItemRepository = contentItemRepository;
        this.sourceRepository = sourceRepository;
        this.txService = txService;
        this.csvParser = csvParser;
        this.jsonParser = jsonParser;
        this.identity = identity;
        this.mapper = mapper;
        this.mediaStorage = mediaStorage;
        this.mediaAssetRepository = mediaAssetRepository;
        this.importReview = importReview;
    }

    public ImportJobServiceImpl(
            ImportJobRepository jobRepository,
            ImportJobRowRepository rowRepository,
            ContentSourceRepository sourceRepository,
            ImportJobTxService txService,
            WordCsvParser csvParser,
            QuestionBankJsonParser jsonParser,
            IdentityEvents identity,
            ObjectMapper mapper,
            MediaStorage mediaStorage,
            MediaAssetRepository mediaAssetRepository,
            ImportBatchReviewService importReview) {
        this(
                jobRepository,
                rowRepository,
                null,
                sourceRepository,
                txService,
                csvParser,
                jsonParser,
                identity,
                mapper,
                mediaStorage,
                mediaAssetRepository,
                importReview);
    }

    @Override
    public ContentEvents.CreateImportJobResult createWordCsvImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID defaultSourceId) {
        identity.verifyContentAdmin(actorId);

        if (fileBytes == null || fileBytes.length == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "File must not be empty.");
        }
        if (fileBytes.length > MAX_FILE_SIZE) {
            throw new BusinessException(
                    ErrorCode.PAYLOAD_TOO_LARGE, "File size exceeds 5 MiB maximum limit.");
        }

        String normalizedNamespace = normalizeNamespace(namespace);
        String sanitizedFilename = sanitizeOriginalFilename(originalFilename, "import.csv");

        String fileSha256 = sha256Hex(fileBytes);
        String requestHash =
                sha256Hex(
                        "VOCABULARY_CSV:"
                                + normalizedNamespace
                                + ":"
                                + fileSha256
                                + (defaultSourceId != null ? ":" + defaultSourceId : ""));

        Optional<ImportJob> existing =
                jobRepository.findByCreatedByAndRequestId(actorId, requestId);
        if (existing.isPresent()) {
            ImportJob existingJob = existing.get();
            if (existingJob.getRequestHash().equals(requestHash)) {
                log.info(
                        "Replaying existing import job {} for request {}",
                        existingJob.getId(),
                        requestId);
                return replay(existingJob, fileBytes);
            } else {
                throw new BusinessException(
                        ErrorCode.CONFLICT,
                        "Request ID already used with different file or parameters.");
            }
        }

        requirePublishableSource(defaultSourceId);

        // Parse CSV outside of DB transaction
        Set<UUID> existingSources =
                new HashSet<>(
                        sourceRepository.findAll().stream()
                                .filter(ContentSource::availableForPublication)
                                .map(ContentSource::getId)
                                .toList());

        WordCsvParser.ParseResult parseResult =
                csvParser.parse(fileBytes, existingSources, defaultSourceId);

        UUID jobId = UUID.randomUUID();
        String objectKey = "imports/" + jobId + "/input";

        ImportJob job =
                new ImportJob(
                        jobId,
                        actorId,
                        requestId,
                        requestHash,
                        "VOCABULARY_CSV",
                        normalizedNamespace,
                        sanitizedFilename,
                        mediaStorage.bucket(),
                        objectKey,
                        (long) fileBytes.length,
                        fileSha256,
                        Instant.now().plusSeconds(600));

        List<ImportJobRow> rows = new ArrayList<>(parseResult.rows().size());
        for (WordCsvParser.ParsedRow pr : parseResult.rows()) {
            rows.add(
                    new ImportJobRow(
                            jobId,
                            pr.rowNumber(),
                            pr.inputHash(),
                            pr.externalKey(),
                            pr.payloadJson(),
                            pr.status(),
                            pr.errorsJson()));
        }

        StorageAllocation allocation =
                StorageAllocation.forImportJob(
                        UUID.randomUUID(),
                        TEMP_POOL_ID,
                        "import:" + jobId,
                        jobId,
                        (long) fileBytes.length,
                        "RESERVED",
                        mediaStorage.bucket(),
                        objectKey);

        return storeInput(job, rows, allocation, fileBytes);
    }

    @Override
    public ContentEvents.CreateImportJobResult createQuestionBankJsonImportJob(
            UUID actorId,
            UUID requestId,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID defaultSourceId,
            UUID defaultTopicId) {
        identity.verifyContentAdmin(actorId);

        if (fileBytes == null || fileBytes.length == 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "File must not be empty.");
        }
        if (fileBytes.length > MAX_FILE_SIZE) {
            throw new BusinessException(
                    ErrorCode.PAYLOAD_TOO_LARGE, "File size exceeds 5 MiB maximum limit.");
        }

        String normalizedNamespace = normalizeNamespace(namespace);
        String sanitizedFilename = sanitizeOriginalFilename(originalFilename, "import.json");

        // Excel được đổi sang JSON rút gọn ngay tại đây, các bước sau không cần biết
        if (XlsxImportConverter.isXlsx(fileBytes)) {
            fileBytes = XlsxImportConverter.toJson(fileBytes, mapper);
            if (fileBytes.length > MAX_FILE_SIZE) {
                throw new BusinessException(
                        ErrorCode.PAYLOAD_TOO_LARGE, "Imported content exceeds 5 MiB limit.");
            }
        }

        fileBytes = injectDefaultSourceId(fileBytes, defaultSourceId);
        fileBytes = injectDefaultTopicId(fileBytes, defaultTopicId);
        if (fileBytes.length > MAX_FILE_SIZE) {
            throw new BusinessException(
                    ErrorCode.PAYLOAD_TOO_LARGE, "Imported content exceeds 5 MiB limit.");
        }

        String fileSha256 = sha256Hex(fileBytes);
        String requestHash =
                sha256Hex(
                        "QUESTIONS_JSON:"
                                + normalizedNamespace
                                + ":"
                                + fileSha256
                                + (defaultSourceId != null ? ":" + defaultSourceId : "")
                                + (defaultTopicId != null ? ":topic:" + defaultTopicId : ""));

        Optional<ImportJob> existing =
                jobRepository.findByCreatedByAndRequestId(actorId, requestId);
        if (existing.isPresent()) {
            ImportJob existingJob = existing.get();
            if (existingJob.getRequestHash().equals(requestHash)) {
                log.info(
                        "Replaying existing question bank import job {} for request {}",
                        existingJob.getId(),
                        requestId);
                return replay(existingJob, fileBytes);
            } else {
                throw new BusinessException(
                        ErrorCode.CONFLICT,
                        "Request ID already used with different file or parameters.");
            }
        }

        requirePublishableSource(defaultSourceId);
        requirePublishedGrammarTopic(defaultTopicId);

        Set<UUID> existingSources =
                new HashSet<>(
                        sourceRepository.findAll().stream()
                                .filter(ContentSource::availableForPublication)
                                .map(ContentSource::getId)
                                .toList());

        Map<String, List<SimpleImportNormalizer.MediaRef>> mediaCache = new java.util.HashMap<>();
        QuestionBankJsonParser.ParseResult parseResult =
                jsonParser.parse(
                        fileBytes,
                        existingSources,
                        filename ->
                                mediaCache.computeIfAbsent(
                                        filename,
                                        key ->
                                                mediaAssetRepository
                                                        .findByPurposeAndStatusAndOriginalFilename(
                                                                "CONTENT", "READY", key)
                                                        .stream()
                                                        .map(
                                                                asset ->
                                                                        new SimpleImportNormalizer
                                                                                .MediaRef(
                                                                                asset.getId(),
                                                                                asset
                                                                                        .getMediaType(),
                                                                                asset
                                                                                        .getDurationMs()))
                                                        .toList()));

        UUID jobId = UUID.randomUUID();
        String objectKey = "imports/" + jobId + "/input";

        ImportJob job =
                new ImportJob(
                        jobId,
                        actorId,
                        requestId,
                        requestHash,
                        "QUESTIONS_JSON",
                        normalizedNamespace,
                        sanitizedFilename,
                        mediaStorage.bucket(),
                        objectKey,
                        (long) fileBytes.length,
                        fileSha256,
                        Instant.now().plusSeconds(600));

        List<ImportJobRow> rows = new ArrayList<>(parseResult.rows().size());
        for (QuestionBankJsonParser.ParsedRow pr : parseResult.rows()) {
            rows.add(
                    new ImportJobRow(
                            jobId,
                            pr.rowNumber(),
                            pr.inputHash(),
                            pr.externalKey(),
                            pr.payloadJson(),
                            pr.status(),
                            pr.errorsJson()));
        }

        StorageAllocation allocation =
                StorageAllocation.forImportJob(
                        UUID.randomUUID(),
                        TEMP_POOL_ID,
                        "import:" + jobId,
                        jobId,
                        (long) fileBytes.length,
                        "RESERVED",
                        mediaStorage.bucket(),
                        objectKey);

        return storeInput(job, rows, allocation, fileBytes);
    }

    private ContentEvents.CreateImportJobResult storeInput(
            ImportJob job, List<ImportJobRow> rows, StorageAllocation allocation, byte[] bytes) {
        if (!mediaStorage.isAvailable()) {
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Import storage is disabled.");
        }
        try {
            txService.createJobWithRows(job, rows, allocation);
        } catch (org.springframework.dao.DataIntegrityViolationException ex) {
            var existing =
                    jobRepository.findByCreatedByAndRequestId(
                            job.getCreatedBy(), job.getRequestId());
            if (existing.isEmpty()) {
                throw ex;
            }
            if (!existing.get().getRequestHash().equals(job.getRequestHash())) {
                throw new BusinessException(
                        ErrorCode.CONFLICT,
                        "Request ID already used with different file or parameters.");
            }
            return replay(existing.get(), bytes);
        }

        writeInput(job, bytes);
        verifyStoredInput(job);
        return new ContentEvents.CreateImportJobResult(
                false, toView(txService.finishUpload(job.getId(), job.getCreatedBy())));
    }

    private void writeInput(ImportJob job, byte[] bytes) {
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile("import-upload-", ".bin");
            Files.write(tempFile, bytes);
            String mime =
                    "QUESTIONS_JSON".equals(job.getImportType()) ? "application/json" : "text/csv";
            mediaStorage.putIfAbsent(job.getInputObjectKey(), tempFile, mime, job.getInputSha256());
        } catch (java.io.IOException | com.masterenglish.api.common.storage.StorageException ex) {
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Could not confirm import input storage.");
        } finally {
            if (tempFile != null) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (java.io.IOException ex) {
                    log.warn("Could not remove local scratch file for import job {}", job.getId());
                }
            }
        }
    }

    private ContentEvents.CreateImportJobResult replay(ImportJob job, byte[] bytes) {
        if ("UPLOADING".equals(job.getStatus())) {
            if (!Instant.now().isBefore(job.getUploadExpiresAt())) {
                throw new BusinessException(ErrorCode.CONFLICT, "Import upload expired.");
            }
            try {
                verifyStoredInput(job);
            } catch (com.masterenglish.api.common.storage.StorageObjectNotFoundException ex) {
                writeInput(job, bytes);
                verifyStoredInput(job);
            }
            job = txService.finishUpload(job.getId(), job.getCreatedBy());
        }
        return new ContentEvents.CreateImportJobResult(true, toView(job));
    }

    private void verifyStoredInput(ImportJob job) {
        try (var input = mediaStorage.openStream(job.getInputObjectKey())) {
            byte[] stored = input.readNBytes(Math.toIntExact(job.getDeclaredSizeBytes()) + 1);
            if (stored.length != job.getDeclaredSizeBytes()
                    || !sha256Hex(stored).equals(job.getInputSha256())) {
                throw new BusinessException(
                        ErrorCode.SERVICE_UNAVAILABLE, "Could not confirm import input storage.");
            }
        } catch (java.io.IOException ex) {
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Could not confirm import input storage.");
        }
    }

    @Override
    public PageResponse<ContentEvents.ImportJobView> findJobs(UUID actorId, Pageable pageable) {
        identity.verifyContentAdmin(actorId);
        return PageResponse.from(jobRepository.findReviewableJobs(actorId, pageable), this::toView);
    }

    @Override
    public ContentEvents.ImportJobView getJob(UUID actorId, UUID jobId) {
        identity.verifyContentAdmin(actorId);
        ImportJob job =
                jobRepository
                        .findById(jobId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Import job not found: " + jobId));

        if (!job.getCreatedBy().equals(actorId) && !ImportBatchReviewService.isReviewable(job)) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Import job not found: " + jobId);
        }

        return toView(job);
    }

    @Override
    public PageResponse<ContentEvents.ImportJobRowView> getJobRows(
            UUID actorId, UUID jobId, String status, Pageable pageable) {
        identity.verifyContentAdmin(actorId);
        ImportJob job =
                jobRepository
                        .findById(jobId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Import job not found: " + jobId));

        boolean owner = job.getCreatedBy().equals(actorId);
        if (!owner && !ImportBatchReviewService.isReviewable(job)) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Import job not found: " + jobId);
        }

        String filter = owner ? status : "SUCCESS";
        Page<ImportJobRow> page =
                (filter != null && !filter.isBlank())
                        ? rowRepository.findByJobIdAndStatusOrderByRowNumberAsc(
                                jobId, filter.toUpperCase(java.util.Locale.ROOT), pageable)
                        : rowRepository.findByJobIdOrderByRowNumberAsc(jobId, pageable);
        var enriched = importReview.enrichRows(job, page.getContent(), owner);

        List<ContentEvents.ImportJobRowView> rowViews =
                page.getContent().stream()
                        .map(
                                r ->
                                        new ContentEvents.ImportJobRowView(
                                                r.getJobId(),
                                                r.getRowNumber(),
                                                r.getExternalKey(),
                                                r.getStatus(),
                                                r.getResultContentItemId(),
                                                r.getErrors(),
                                                r.getProcessedAt(),
                                                owner && "VALID".equals(r.getStatus())
                                                        ? readRowPreview(r)
                                                        : null,
                                                enriched.reviewItems()
                                                        .getOrDefault(r.getRowNumber(), List.of()),
                                                enriched.publishIssues()
                                                        .getOrDefault(r.getRowNumber(), List.of())))
                        .toList();

        return new PageResponse<>(
                rowViews,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext());
    }

    private void requirePublishableSource(UUID sourceId) {
        if (sourceId == null) {
            return;
        }
        ContentSource src =
                sourceRepository
                        .findById(sourceId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.VALIDATION_ERROR,
                                                "Nguồn trích dẫn không tồn tại: " + sourceId));
        if (!src.availableForPublication()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Nguồn trích dẫn phải đang ACTIVE và có giấy phép/ghi chú quyền.");
        }
    }

    private void requirePublishedGrammarTopic(UUID topicId) {
        if (topicId == null) {
            return;
        }
        ContentItem topic =
                contentItemRepository
                        .findById(topicId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.VALIDATION_ERROR,
                                                "Chủ điểm mặc định phải là chủ điểm ngữ pháp đã"
                                                        + " xuất bản."));
        if (!"GRAMMAR_TOPIC".equals(topic.getContentType())
                || topic.getPublishedRevisionId() == null
                || topic.isArchived()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Chủ điểm mặc định phải là chủ điểm ngữ pháp đã xuất bản.");
        }
    }

    private byte[] injectDefaultSourceId(byte[] fileBytes, UUID defaultSourceId) {
        if (defaultSourceId == null) {
            return fileBytes;
        }
        try {
            JsonNode root = mapper.readTree(fileBytes);
            if (root instanceof ObjectNode obj
                    && (!obj.hasNonNull("source_id")
                            || obj.path("source_id").asText("").isBlank())) {
                obj.put("source_id", defaultSourceId.toString());
                return mapper.writeValueAsBytes(obj);
            }
        } catch (Exception ignored) {
            // Giữ nguyên bytes lỗi để jsonParser trả đúng lỗi cú pháp chuẩn.
        }
        return fileBytes;
    }

    private byte[] injectDefaultTopicId(byte[] fileBytes, UUID defaultTopicId) {
        if (defaultTopicId == null) {
            return fileBytes;
        }
        try {
            JsonNode root = mapper.readTree(fileBytes);
            JsonNode itemsNode = root.path("items");
            if (!(root instanceof ObjectNode obj) || !itemsNode.isArray()) {
                return fileBytes;
            }
            boolean changed = false;
            for (JsonNode entry : itemsNode) {
                if (!(entry instanceof ObjectNode itemObj) || itemObj.has("children")) {
                    continue;
                }
                if (!"GRAMMAR".equalsIgnoreCase(itemObj.path("category").asText("").strip())) {
                    continue;
                }
                JsonNode existing = itemObj.path("topic_ids");
                if (!existing.isArray() || existing.isEmpty()) {
                    itemObj.putArray("topic_ids").add(defaultTopicId.toString());
                    changed = true;
                }
            }
            if (changed) {
                return mapper.writeValueAsBytes(obj);
            }
        } catch (Exception ignored) {
            // Giữ nguyên bytes lỗi để jsonParser trả đúng lỗi cú pháp chuẩn.
        }
        return fileBytes;
    }

    private Map<String, Object> readRowPreview(ImportJobRow row) {
        try {
            return importReview.previewData(mapper.readTree(row.getPayload()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("Stored import row is unreadable.", ex);
        }
    }

    @Override
    public ContentEvents.ConfirmImportJobResult confirmJob(UUID actorId, UUID jobId) {
        identity.verifyContentAdmin(actorId);

        ImportJob job = txService.claimForConfirm(jobId, actorId);

        if ("COMPLETED".equals(job.getStatus())
                || "PARTIAL_SUCCESS".equals(job.getStatus())
                || "FAILED".equals(job.getStatus())) {
            return new ContentEvents.ConfirmImportJobResult(
                    job.getId(),
                    job.getStatus(),
                    job.getTotalRows(),
                    job.getSuccessRows(),
                    job.getFailedRows(),
                    job.getSkippedRows());
        }

        List<ImportJobRow> rows = rowRepository.findByJobIdOrderByRowNumberAsc(jobId);
        int success = 0;
        int failed = 0;
        int skipped = 0;

        for (ImportJobRow row : rows) {
            if ("SUCCESS".equals(row.getStatus())) {
                success++;
                continue;
            }
            if ("INVALID".equals(row.getStatus()) || "FAILED".equals(row.getStatus())) {
                failed++;
                continue;
            }
            if ("SKIPPED".equals(row.getStatus())) {
                skipped++;
                continue;
            }

            // Valid or Pending row
            try {
                UUID sourceId = null;
                String cleanPayload = row.getPayload();
                try {
                    var payloadNode = mapper.readTree(row.getPayload());
                    if (payloadNode
                                    instanceof
                                    com.fasterxml.jackson.databind.node.ObjectNode objNode
                            && objNode.hasNonNull("source_id")) {
                        sourceId = UUID.fromString(objNode.get("source_id").asText());
                        objNode.remove("source_id");
                        cleanPayload = objNode.toString();
                    }
                } catch (Exception ignored) {
                }

                if ("QUESTIONS_JSON".equals(job.getImportType())) {
                    txService.processQuestionBankRow(
                            jobId,
                            job.getClaimToken(),
                            row.getRowNumber(),
                            actorId,
                            job.getImportNamespace(),
                            row.getExternalKey(),
                            cleanPayload,
                            sourceId);
                } else {
                    txService.processWordRow(
                            jobId,
                            job.getClaimToken(),
                            row.getRowNumber(),
                            actorId,
                            job.getImportNamespace(),
                            row.getExternalKey(),
                            cleanPayload,
                            sourceId);
                }
                success++;
            } catch (BusinessException e) {
                if (e.getErrorCode() == ErrorCode.ACCESS_DENIED
                        || e.getErrorCode() == ErrorCode.UNAUTHENTICATED
                        || (e.getErrorCode() == ErrorCode.CONFLICT
                                && "Import job claim is no longer active."
                                        .equals(e.getMessage()))) {
                    throw e;
                }
                log.warn("Row {} business failure: {}", row.getRowNumber(), e.getErrorCode());
                failed++;
                ArrayNode errNode = mapper.createArrayNode();
                String safeMessage =
                        e.getErrorCode() == ErrorCode.INTERNAL_ERROR
                                ? "Row processing failed due to an internal error."
                                : e.getMessage();
                errNode.addObject().put("field", "row").put("message", safeMessage);
                txService.markRowFailed(
                        jobId, job.getClaimToken(), row.getRowNumber(), errNode.toString());
            } catch (Exception e) {
                log.warn(
                        "Row {} execution failed with {}",
                        row.getRowNumber(),
                        e.getClass().getSimpleName());
                failed++;
                ArrayNode errNode = mapper.createArrayNode();
                errNode.addObject()
                        .put("field", "row")
                        .put("message", "Row processing failed due to an internal error.");
                txService.markRowFailed(
                        jobId, job.getClaimToken(), row.getRowNumber(), errNode.toString());
            }
        }

        if ("QUESTIONS_JSON".equals(job.getImportType())
                && success == rows.size()
                && !rows.isEmpty()) {
            createImportedSet(job, actorId);
        }

        ImportJob finalized =
                txService.finalizeJob(jobId, job.getClaimToken(), success, failed, skipped);

        return new ContentEvents.ConfirmImportJobResult(
                finalized.getId(),
                finalized.getStatus(),
                finalized.getTotalRows(),
                finalized.getSuccessRows(),
                finalized.getFailedRows(),
                finalized.getSkippedRows());
    }

    /** Tệp có "set" ở gốc: tạo bản nháp bộ đề gồm mọi dòng theo thứ tự trong tệp. */
    private void createImportedSet(ImportJob job, UUID actorId) {
        JsonNode root;
        try (var input = mediaStorage.openStream(job.getInputObjectKey())) {
            root = mapper.readTree(input.readNBytes(Math.toIntExact(MAX_FILE_SIZE)));
        } catch (java.io.IOException ex) {
            throw new BusinessException(
                    ErrorCode.SERVICE_UNAVAILABLE, "Could not read import input.");
        }
        if (root.has("set")) {
            txService.createImportedSet(
                    job.getId(),
                    job.getClaimToken(),
                    actorId,
                    job.getImportNamespace(),
                    root,
                    rowRepository.findByJobIdOrderByRowNumberAsc(job.getId()));
        }
    }

    private ContentEvents.ImportJobView toView(ImportJob j) {
        return new ContentEvents.ImportJobView(
                j.getId(),
                j.getCreatedBy(),
                j.getRequestId(),
                j.getRequestHash(),
                j.getImportType(),
                j.getImportNamespace(),
                j.getOriginalFilename(),
                j.getDeclaredSizeBytes(),
                j.getInputSha256(),
                j.getUploadExpiresAt(),
                j.getStatus(),
                j.getTotalRows(),
                j.getSuccessRows(),
                j.getFailedRows(),
                j.getSkippedRows(),
                j.getConfirmedAt(),
                j.getFinishedAt(),
                j.getFailureCode(),
                j.getCreatedAt(),
                j.getUpdatedAt());
    }

    private static String normalizeNamespace(String namespace) {
        if (namespace == null) {
            return "default";
        }
        String trimmed = namespace.strip();
        if (!NAMESPACE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Namespace must be 1-120 characters using letters, digits, '.', '_' or '-'.");
        }
        return trimmed;
    }

    private static String sanitizeOriginalFilename(String rawFilename, String fallback) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return fallback;
        }
        if (NoHtmlValidator.containsHtmlOrControlChars(rawFilename)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Original filename contains invalid characters.");
        }
        int slash = Math.max(rawFilename.lastIndexOf('/'), rawFilename.lastIndexOf('\\'));
        String base = (slash >= 0 ? rawFilename.substring(slash + 1) : rawFilename).strip();
        if (base.isEmpty()) {
            return fallback;
        }
        if (base.contains("..") || base.indexOf('<') >= 0 || base.indexOf('>') >= 0) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Original filename contains invalid characters.");
        }
        return base.length() > 255 ? base.substring(0, 255) : base;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sha256Hex(String str) {
        return sha256Hex(str.getBytes(StandardCharsets.UTF_8));
    }
}
