package com.masterenglish.api.common.events;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.api.PageResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

@Component
public class ContentEvents {
    private final ModuleEvents events;

    ContentEvents(ModuleEvents events) {
        this.events = events;
    }

    public Optional<String> snapshot(UUID itemId, UUID revisionId, String type, boolean lock) {
        return events.request(
                reply -> new SnapshotRequested(itemId, revisionId, type, lock, reply));
    }

    /**
     * Checks every sealed revision against current revocation and external-AI source grants.
     * Unknown revisions and revisions without an explicit source grant are denied.
     */
    public boolean isTutorProcessingAllowed(List<UUID> revisionIds) {
        return isTutorProcessingAllowed(revisionIds, false);
    }

    public boolean isTutorProcessingAllowed(List<UUID> revisionIds, boolean lock) {
        return events.request(
                reply ->
                        new TutorProcessingPermissionRequested(
                                List.copyOf(revisionIds), lock, reply));
    }

    public String audioUrl(UUID wordId, UUID revisionId) {
        return events.request(reply -> new AudioUrlRequested(wordId, revisionId, reply));
    }

    public Map<UUID, String> audioUrls(Map<UUID, UUID> wordRevisions) {
        if (wordRevisions == null || wordRevisions.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> nonNull = new java.util.LinkedHashMap<>();
        wordRevisions.forEach(
                (wordId, revisionId) -> {
                    if (wordId != null && revisionId != null) {
                        nonNull.put(wordId, revisionId);
                    }
                });
        if (nonNull.isEmpty()) {
            return Map.of();
        }
        return events.request(
                reply ->
                        new AudioUrlsRequested(
                                java.util.Collections.unmodifiableMap(nonNull), reply));
    }

    /**
     * Bulk read-only lookup of published snapshots keyed by {@code revisionId -> itemId}, returning
     * {@code revisionId -> snapshot}.
     */
    public Map<UUID, String> snapshotsByRevision(Map<UUID, UUID> revisionItems, String type) {
        if (revisionItems == null || revisionItems.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> nonNull = new java.util.LinkedHashMap<>();
        revisionItems.forEach(
                (revisionId, itemId) -> {
                    if (revisionId != null && itemId != null) {
                        nonNull.put(revisionId, itemId);
                    }
                });
        if (nonNull.isEmpty()) {
            return Map.of();
        }
        return events.request(
                reply ->
                        new SnapshotsRequested(
                                java.util.Collections.unmodifiableMap(nonNull), type, reply));
    }

    /** Metadata of CONTENT media; ids not found or not CONTENT purpose are absent from the map. */
    public Map<UUID, MediaDescriptor> describeMedia(Set<UUID> mediaIds) {
        return events.request(reply -> new MediaDescriptionRequested(Set.copyOf(mediaIds), reply));
    }

    /** Presigned GET location (5 minutes) when storage is configured and the asset is playable. */
    public Optional<URI> mediaPlaybackLocation(UUID mediaId) {
        return events.request(reply -> new MediaPlaybackRequested(mediaId, reply));
    }

    public String audioUrl(UUID wordId, UUID revisionId, UUID senseId) {
        return events.request(
                reply -> new SenseAudioUrlRequested(wordId, revisionId, senseId, reply));
    }

    public Map<UUID, String> senseAudioUrls(List<SenseAudioTarget> targets) {
        if (targets == null || targets.isEmpty()) {
            return Map.of();
        }
        return events.request(reply -> new SenseAudioUrlsRequested(List.copyOf(targets), reply));
    }

    public boolean hasSource(UUID sourceId) {
        return events.request(reply -> new SourceExistsRequested(sourceId, reply));
    }

    public void createSource(SourceDefinition source) {
        events.<Void>request(reply -> new SourceCreationRequested(source, reply));
    }

    public Optional<UUID> findPublishedRevisionId(String namespace, String externalKey) {
        return events.request(
                reply -> new PublishedRevisionRequested(namespace, externalKey, reply));
    }

    public UUID createAndPublish(DraftDefinition draft) {
        return events.request(reply -> new SeedPublicationRequested(draft, reply));
    }

    public Map<UUID, String> validateManifest(Path manifest) throws IOException {
        try {
            return events.request(reply -> new ManifestValidationRequested(manifest, reply));
        } catch (UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    public int importPortableManifest(Path manifest, UUID actor, Map<UUID, UUID> revisions)
            throws IOException {
        try {
            return events.request(
                    reply ->
                            new PronunciationImportRequested(
                                    manifest, actor, Map.copyOf(revisions), reply));
        } catch (UncheckedIOException exception) {
            throw exception.getCause();
        }
    }

    public void validateSnapshot(UUID itemId, String type, JsonNode data) {
        events.<Void>request(
                reply -> new SnapshotValidationRequested(itemId, type, data.deepCopy(), reply));
    }

    public boolean isGroupedQuestion(UUID questionId) {
        return events.request(reply -> new GroupedQuestionCheckRequested(questionId, reply));
    }

    public boolean isItemActive(UUID itemId) {
        return events.request(reply -> new ContentItemActiveRequested(itemId, reply));
    }

    public void revisionPublished(RevisionPublished event) {
        events.publish(event);
    }

    public void deckFirstPublished(DeckFirstPublished event) {
        events.publish(event);
    }

    public UploadRequestView reserveMediaUpload(UUID actorId, ReserveUploadRequest request) {
        return events.request(reply -> new AdminReserveMediaUpload(actorId, request, reply));
    }

    public StageResult stageMediaUpload(
            UUID actorId,
            UUID uploadRequestId,
            java.io.InputStream inputStream,
            String contentType) {
        return events.request(
                reply ->
                        new AdminStageMediaUpload(
                                actorId, uploadRequestId, inputStream, contentType, reply));
    }

    public CompleteResult completeMediaUpload(UUID actorId, UUID uploadRequestId, boolean sync) {
        return events.request(
                reply -> new AdminCompleteMediaUpload(actorId, uploadRequestId, sync, reply));
    }

    public UploadStatusView getMediaUploadStatus(UUID actorId, UUID uploadRequestId) {
        return events.request(
                reply -> new AdminGetMediaUploadStatus(actorId, uploadRequestId, reply));
    }

    public PageResponse<MediaAssetView> findMediaAssets(
            UUID actorId, String mediaType, String search, Pageable pageable) {
        return events.request(
                reply -> new AdminFindMediaAssets(actorId, mediaType, search, pageable, reply));
    }

    public PageResponse<ImportJobView> findImportJobs(UUID actorId, Pageable pageable) {
        return events.request(reply -> new AdminFindImportJobs(actorId, pageable, reply));
    }

    public String findLatestAuditReason(String action, String entityType, UUID entityId) {
        return events.request(
                reply -> new AdminFindLatestAuditReason(action, entityType, entityId, reply));
    }

    public MediaAssetView getMediaAsset(UUID actorId, UUID assetId) {
        return events.request(reply -> new AdminGetMediaAsset(actorId, assetId, reply));
    }

    public MediaAssetView archiveMediaAsset(UUID actorId, UUID assetId) {
        return events.request(reply -> new AdminArchiveMediaAsset(actorId, assetId, reply));
    }

    public CreateImportJobResult createImportJob(
            UUID actorId,
            UUID requestId,
            String module,
            String namespace,
            String originalFilename,
            byte[] fileBytes) {
        return createImportJob(
                actorId, requestId, module, namespace, originalFilename, fileBytes, null);
    }

    public CreateImportJobResult createImportJob(
            UUID actorId,
            UUID requestId,
            String module,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID sourceId) {
        return createImportJob(
                actorId, requestId, module, namespace, originalFilename, fileBytes, sourceId, null);
    }

    public CreateImportJobResult createImportJob(
            UUID actorId,
            UUID requestId,
            String module,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID sourceId,
            UUID defaultTopicId) {
        return events.request(
                reply ->
                        new AdminCreateImportJob(
                                actorId,
                                requestId,
                                module,
                                namespace,
                                originalFilename,
                                fileBytes,
                                sourceId,
                                defaultTopicId,
                                reply));
    }

    public ImportJobView getImportJob(UUID actorId, UUID jobId) {
        return events.request(reply -> new AdminGetImportJob(actorId, jobId, reply));
    }

    public PageResponse<ImportJobRowView> getImportJobRows(
            UUID actorId, UUID jobId, String status, Pageable pageable) {
        return events.request(
                reply -> new AdminGetImportJobRows(actorId, jobId, status, pageable, reply));
    }

    public ConfirmImportJobResult confirmImportJob(UUID actorId, UUID jobId) {
        return events.request(reply -> new AdminConfirmImportJob(actorId, jobId, reply));
    }

    public record SnapshotRequested(
            UUID itemId,
            UUID revisionId,
            String type,
            boolean lock,
            EventReply<Optional<String>> reply) {}

    public record TutorProcessingPermissionRequested(
            List<UUID> revisionIds, boolean lock, EventReply<Boolean> reply) {}

    public record SnapshotsRequested(
            Map<UUID, UUID> revisionItems, String type, EventReply<Map<UUID, String>> reply) {}

    public record AudioUrlRequested(UUID wordId, UUID revisionId, EventReply<String> reply) {}

    public record AudioUrlsRequested(
            Map<UUID, UUID> wordRevisions, EventReply<Map<UUID, String>> reply) {}

    public record MediaDescriptor(
            UUID id,
            String mediaType,
            String mimeType,
            long fileSizeBytes,
            Integer durationMs,
            String status) {}

    public record MediaDescriptionRequested(
            Set<UUID> mediaIds, EventReply<Map<UUID, MediaDescriptor>> reply) {}

    public record MediaPlaybackRequested(UUID mediaId, EventReply<Optional<URI>> reply) {}

    public record SenseAudioUrlRequested(
            UUID wordId, UUID revisionId, UUID senseId, EventReply<String> reply) {}

    public record SenseAudioTarget(UUID wordId, UUID revisionId, UUID senseId) {}

    public record SenseAudioUrlsRequested(
            List<SenseAudioTarget> targets, EventReply<Map<UUID, String>> reply) {}

    public record SourceExistsRequested(UUID sourceId, EventReply<Boolean> reply) {}

    public record SourceCreationRequested(SourceDefinition source, EventReply<Void> reply) {}

    public record PublishedRevisionRequested(
            String namespace, String externalKey, EventReply<Optional<UUID>> reply) {}

    public record SeedPublicationRequested(DraftDefinition draft, EventReply<UUID> reply) {}

    public record ManifestValidationRequested(Path manifest, EventReply<Map<UUID, String>> reply) {}

    public record PronunciationImportRequested(
            Path manifest, UUID actor, Map<UUID, UUID> revisions, EventReply<Integer> reply) {}

    public record SnapshotValidationRequested(
            UUID itemId, String type, JsonNode data, EventReply<Void> reply) {}

    /** Projections consume this event synchronously in the originating publication transaction. */
    public record RevisionPublished(UUID itemId, UUID revisionId, String type, String snapshot) {}

    /**
     * Persisted via Modulith outbox on the first manual publication of a visible DECK so learners
     * opted into content updates can be notified asynchronously after commit.
     */
    public record DeckFirstPublished(UUID deckId, UUID revisionId, String title, String level) {}

    public record ContentItemActiveRequested(UUID itemId, EventReply<Boolean> reply) {}

    public record SourceDefinition(
            UUID id,
            String title,
            String type,
            String url,
            String author,
            String licenseCode,
            String licenseUrl,
            String attribution,
            String permissionNote,
            UUID actor) {}

    public record DraftDefinition(
            UUID itemId,
            String type,
            UUID actor,
            String namespace,
            String externalKey,
            String snapshot,
            String changeSummary,
            UUID sourceId) {}

    public PageResponse<ItemView> findContentItems(
            String search, String contentType, String status, Pageable pageable) {
        return findContentItems(null, search, contentType, status, pageable);
    }

    public PageResponse<ItemView> findContentItems(
            String domain, String search, String contentType, String status, Pageable pageable) {
        return events.request(
                reply ->
                        new AdminFindContentItems(
                                domain, search, contentType, status, pageable, reply));
    }

    /** Mục nội dung theo id; id không phải mục nội dung thì vắng trong kết quả. */
    public List<ItemView> findContentItemsByIds(Set<UUID> ids) {
        return events.request(reply -> new AdminFindContentItemsByIds(Set.copyOf(ids), reply));
    }

    public ItemView createWordDraft(WordDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateWordDraft(request, actorId, reply));
    }

    public ItemView createDeckDraft(DeckDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateDeckDraft(request, actorId, reply));
    }

    public ItemView createGrammarTopicDraft(GrammarDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateGrammarTopicDraft(request, actorId, reply));
    }

    public ItemView createGrammarLessonDraft(GrammarDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateGrammarLessonDraft(request, actorId, reply));
    }

    public ItemView createQuestionDraft(QuestionDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateQuestionDraft(request, actorId, reply));
    }

    public ItemView createQuestionGroupDraft(QuestionGroupDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreateQuestionGroupDraft(request, actorId, reply));
    }

    public ItemView createPracticeSetDraft(PracticeSetDraft request, UUID actorId) {
        return events.request(reply -> new AdminCreatePracticeSetDraft(request, actorId, reply));
    }

    public RevisionView submitRevision(UUID revisionId, UUID actorId) {
        return events.request(reply -> new AdminSubmitRevision(revisionId, actorId, reply));
    }

    public RevisionView approveRevision(UUID revisionId, String reviewNote, UUID actorId) {
        return events.request(
                reply -> new AdminApproveRevision(revisionId, reviewNote, actorId, reply));
    }

    public RevisionView rejectRevision(UUID revisionId, String reviewNote, UUID actorId) {
        return events.request(
                reply -> new AdminRejectRevision(revisionId, reviewNote, actorId, reply));
    }

    public RevisionView publishRevision(UUID revisionId, UUID actorId) {
        return events.request(reply -> new AdminPublishRevision(revisionId, actorId, reply));
    }

    public BundleResult submitBundle(UUID setId, UUID actorId) {
        return events.request(reply -> new AdminSubmitBundle(setId, actorId, reply));
    }

    public BundleResult publishBundle(UUID setId, UUID actorId) {
        return events.request(reply -> new AdminPublishBundle(setId, actorId, reply));
    }

    public record AdminSubmitBundle(UUID setId, UUID actorId, EventReply<BundleResult> reply) {}

    public record AdminPublishBundle(UUID setId, UUID actorId, EventReply<BundleResult> reply) {}

    public record BundleIssue(UUID itemId, String contentType, String code, String message) {}

    public record BundleResult(boolean success, int processed, List<BundleIssue> issues) {}

    public void archiveContentItem(UUID itemId, String reason, UUID actorId) {
        events.<Void>request(reply -> new AdminArchiveContentItem(itemId, reason, actorId, reply));
    }

    public void unpublishContentItem(UUID itemId, String reason, UUID actorId) {
        events.<Void>request(
                reply -> new AdminUnpublishContentItem(itemId, reason, actorId, reply));
    }

    public PageResponse<SourceView> findSources(String search, Pageable pageable) {
        return events.request(reply -> new AdminFindSources(search, pageable, reply));
    }

    public SourceView createSource(AdminSource request, UUID actorId) {
        return events.request(reply -> new AdminCreateSource(request, actorId, reply));
    }

    public PageResponse<AuditEntry> findAuditLogs(
            String search, String entityType, Pageable pageable) {
        return events.request(reply -> new AdminFindAuditLogs(search, entityType, pageable, reply));
    }

    public void recordAuditLog(
            UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            String metadata,
            String reason) {
        events.<Void>request(
                reply ->
                        new AdminRecordAuditLog(
                                actorId, action, entityType, entityId, metadata, reason, reply));
    }

    public long getStorageReadyBytes() {
        return events.request(reply -> new AdminGetStorageReadyBytes(reply));
    }

    public long getStorageQuotaBytes() {
        return events.request(reply -> new AdminGetStorageQuotaBytes(reply));
    }

    public long getStorageReadyCount() {
        return events.request(reply -> new AdminGetStorageReadyCount(reply));
    }

    public List<AuditEntry> getRecentActivities(int limit) {
        return getRecentActivities(limit, false);
    }

    public List<AuditEntry> getRecentActivities(int limit, boolean contentOnly) {
        return events.request(reply -> new AdminGetRecentActivities(limit, contentOnly, reply));
    }

    public long countTotalContentItems() {
        return events.request(reply -> new AdminCountTotalContentItems(reply));
    }

    public long countPendingReviewRevisions() {
        return events.request(reply -> new AdminCountPendingReviewRevisions(reply));
    }

    public ItemDetailView getContentItemDetail(UUID itemId) {
        return events.request(reply -> new AdminGetContentItemDetail(itemId, reply));
    }

    public PageResponse<RevisionHistoryView> getRevisionHistory(UUID itemId, Pageable pageable) {
        return events.request(reply -> new AdminGetRevisionHistory(itemId, pageable, reply));
    }

    public RevisionView updateDraftRevision(DraftEdit request, UUID actorId) {
        return events.request(reply -> new AdminUpdateDraftRevision(request, actorId, reply));
    }

    public RevisionView createRevisionFromPublished(RevisionClone request, UUID actorId) {
        return events.request(
                reply -> new AdminCreateRevisionFromPublished(request, actorId, reply));
    }

    public ValidationView validateRevision(UUID revisionId) {
        return events.request(reply -> new AdminValidateRevision(revisionId, reply));
    }

    public SourceView updateSource(UpdateSource request, UUID actorId) {
        return events.request(reply -> new AdminUpdateSource(request, actorId, reply));
    }

    public record ItemView(
            UUID id,
            String title,
            String code,
            String module,
            String type,
            String status,
            int versionNo,
            String summary,
            String author,
            String reviewer,
            Instant updatedAt,
            String level,
            UUID latestRevisionId) {}

    public record ItemDetailView(
            UUID id,
            UUID revisionId,
            String contentType,
            String status,
            int versionNo,
            long version,
            long itemVersion,
            Map<String, Object> data,
            List<UUID> sourceIds,
            String changeSummary,
            UUID createdBy,
            UUID reviewedBy,
            Instant reviewedAt,
            String reviewNote,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt) {}

    public record RevisionView(
            UUID revisionId,
            UUID contentItemId,
            String status,
            int versionNo,
            String reviewNote,
            Instant publishedAt,
            Instant updatedAt,
            long version) {
        public RevisionView(
                UUID revisionId,
                UUID contentItemId,
                String status,
                int versionNo,
                String reviewNote,
                Instant publishedAt,
                Instant updatedAt) {
            this(
                    revisionId,
                    contentItemId,
                    status,
                    versionNo,
                    reviewNote,
                    publishedAt,
                    updatedAt,
                    0L);
        }
    }

    public record RevisionHistoryView(
            UUID revisionId,
            UUID contentItemId,
            int versionNo,
            String status,
            long version,
            String changeSummary,
            List<UUID> sourceIds,
            UUID createdBy,
            UUID reviewedBy,
            Instant reviewedAt,
            String reviewNote,
            Instant publishedAt,
            Instant createdAt,
            Instant updatedAt) {}

    public record ValidationView(
            boolean valid, List<com.masterenglish.api.common.error.FieldViolation> errors) {}

    public record DraftEdit(
            UUID revisionId,
            long expectedVersion,
            Map<String, Object> data,
            List<UUID> sourceIds,
            String changeSummary) {}

    public record RevisionClone(
            UUID itemId, UUID baseRevisionId, Long expectedItemVersion, String changeSummary) {}

    public record UpdateSource(
            UUID sourceId,
            String title,
            String sourceType,
            String sourceUrl,
            String author,
            String licenseCode,
            String licenseUrl,
            String attribution,
            String permissionNote,
            String status) {}

    public record SourceView(
            UUID id,
            String title,
            String sourceType,
            String sourceUrl,
            String author,
            String licenseCode,
            String status,
            Instant createdAt,
            String licenseUrl,
            String attribution,
            String permissionNote,
            boolean aiProcessingAllowed) {}

    public record AuditEntry(
            UUID id,
            String actorEmail,
            String actorName,
            String action,
            String entityType,
            UUID entityId,
            String details,
            String ipAddress,
            Instant timestamp,
            String severity) {}

    public record WordDraft(
            String lemma,
            String partOfSpeech,
            String cefrLevel,
            String meaningVi,
            String definitionEn,
            String ipa,
            List<String> examplesEn,
            List<String> examplesVi,
            UUID sourceId,
            String changeSummary,
            List<WordSenseDraft> extraSenses) {}

    /** Nghĩa thứ 2 trở đi của từ mới; nghĩa đầu nằm ở các trường phẳng của {@link WordDraft}. */
    public record WordSenseDraft(
            String partOfSpeech,
            String cefrLevel,
            String meaningVi,
            String definitionEn,
            List<String> examplesEn,
            List<String> examplesVi) {}

    public record DeckDraft(
            String title,
            String description,
            String level,
            List<UUID> wordSenseIds,
            UUID sourceId,
            String changeSummary) {}

    public record AdminSource(
            String title,
            String sourceType,
            String sourceUrl,
            String author,
            String licenseCode,
            String licenseUrl,
            String attribution,
            String permissionNote) {}

    public record GrammarDraft(
            Map<String, Object> data, List<UUID> sourceIds, String changeSummary) {}

    public record QuestionDraft(
            Map<String, Object> data, List<UUID> sourceIds, String changeSummary) {}

    public record QuestionGroupDraft(
            Map<String, Object> data, List<UUID> sourceIds, String changeSummary) {}

    public record PracticeSetDraft(
            Map<String, Object> data, List<UUID> sourceIds, String changeSummary) {}

    public record AdminFindContentItems(
            String domain,
            String search,
            String contentType,
            String status,
            Pageable pageable,
            EventReply<PageResponse<ItemView>> reply) {}

    public record AdminFindContentItemsByIds(Set<UUID> ids, EventReply<List<ItemView>> reply) {}

    public record AdminCreateWordDraft(
            WordDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreateDeckDraft(
            DeckDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreateGrammarTopicDraft(
            GrammarDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreateGrammarLessonDraft(
            GrammarDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreateQuestionDraft(
            QuestionDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreateQuestionGroupDraft(
            QuestionGroupDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminCreatePracticeSetDraft(
            PracticeSetDraft request, UUID actorId, EventReply<ItemView> reply) {}

    public record AdminSubmitRevision(
            UUID revisionId, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminApproveRevision(
            UUID revisionId, String reviewNote, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminRejectRevision(
            UUID revisionId, String reviewNote, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminPublishRevision(
            UUID revisionId, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminArchiveContentItem(
            UUID itemId, String reason, UUID actorId, EventReply<Void> reply) {}

    public record AdminUnpublishContentItem(
            UUID itemId, String reason, UUID actorId, EventReply<Void> reply) {}

    public record AdminFindSources(
            String search, Pageable pageable, EventReply<PageResponse<SourceView>> reply) {}

    public record AdminCreateSource(
            AdminSource request, UUID actorId, EventReply<SourceView> reply) {}

    public record AdminFindAuditLogs(
            String search,
            String entityType,
            Pageable pageable,
            EventReply<PageResponse<AuditEntry>> reply) {}

    public record AdminRecordAuditLog(
            UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            String metadata,
            String reason,
            EventReply<Void> reply) {}

    public record AdminGetStorageReadyBytes(EventReply<Long> reply) {}

    public record AdminGetStorageQuotaBytes(EventReply<Long> reply) {}

    public record AdminGetStorageReadyCount(EventReply<Long> reply) {}

    public record AdminGetRecentActivities(
            int limit, boolean contentOnly, EventReply<List<AuditEntry>> reply) {
        public AdminGetRecentActivities(int limit, EventReply<List<AuditEntry>> reply) {
            this(limit, false, reply);
        }
    }

    public record AdminCountTotalContentItems(EventReply<Long> reply) {}

    public record AdminCountPendingReviewRevisions(EventReply<Long> reply) {}

    public record AdminGetContentItemDetail(UUID itemId, EventReply<ItemDetailView> reply) {}

    public record AdminGetRevisionHistory(
            UUID itemId, Pageable pageable, EventReply<PageResponse<RevisionHistoryView>> reply) {}

    public record AdminUpdateDraftRevision(
            DraftEdit request, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminCreateRevisionFromPublished(
            RevisionClone request, UUID actorId, EventReply<RevisionView> reply) {}

    public record AdminValidateRevision(UUID revisionId, EventReply<ValidationView> reply) {}

    public record AdminUpdateSource(
            UpdateSource request, UUID actorId, EventReply<SourceView> reply) {}

    public record ReserveUploadRequest(
            String fileName, Long declaredSizeBytes, String mimeType, UUID sourceId) {}

    public record UploadRequestView(
            UUID uploadRequestId,
            UUID mediaId,
            String uploadUrl,
            Instant expiresAt,
            String status,
            long maxSizeBytes) {}

    public record UploadStatusView(
            UUID uploadRequestId,
            UUID mediaId,
            String status,
            Instant expiresAt,
            Long declaredSizeBytes,
            String declaredMimeType,
            Long stagedSizeBytes,
            String stagedSha256,
            Instant stagedAt,
            Instant finishedAt,
            String failureCode) {}

    public record MediaAssetView(
            UUID id,
            String mediaType,
            String purpose,
            String originalFilename,
            String mimeType,
            Long fileSizeBytes,
            Integer durationMs,
            Integer width,
            Integer height,
            String checksumSha256,
            UUID sourceId,
            UUID uploadedBy,
            String status,
            String failureCode,
            Instant archivedAt,
            Instant createdAt,
            Instant updatedAt) {}

    public record StageResult(
            UUID uploadRequestId,
            UUID mediaId,
            long sizeBytes,
            String sha256Checksum,
            String status) {}

    public record CompleteResult(
            UUID uploadRequestId,
            UUID mediaId,
            String status,
            Instant verificationDeadlineAt,
            UUID claimToken,
            Instant leaseUntil,
            boolean leaseAcquired,
            Long stagedSizeBytes,
            String stagedSha256) {}

    public record AdminReserveMediaUpload(
            UUID actorId, ReserveUploadRequest request, EventReply<UploadRequestView> reply) {}

    public record AdminStageMediaUpload(
            UUID actorId,
            UUID uploadRequestId,
            java.io.InputStream inputStream,
            String contentType,
            EventReply<StageResult> reply) {}

    public record AdminCompleteMediaUpload(
            UUID actorId, UUID uploadRequestId, boolean sync, EventReply<CompleteResult> reply) {}

    public record AdminGetMediaUploadStatus(
            UUID actorId, UUID uploadRequestId, EventReply<UploadStatusView> reply) {}

    public record AdminFindMediaAssets(
            UUID actorId,
            String mediaType,
            String search,
            Pageable pageable,
            EventReply<PageResponse<MediaAssetView>> reply) {}

    public record AdminFindImportJobs(
            UUID actorId, Pageable pageable, EventReply<PageResponse<ImportJobView>> reply) {}

    public record AdminFindLatestAuditReason(
            String action, String entityType, UUID entityId, EventReply<String> reply) {}

    public record AdminGetMediaAsset(
            UUID actorId, UUID assetId, EventReply<MediaAssetView> reply) {}

    public record AdminArchiveMediaAsset(
            UUID actorId, UUID assetId, EventReply<MediaAssetView> reply) {}

    public record ImportJobView(
            UUID id,
            UUID createdBy,
            UUID requestId,
            String requestHash,
            String importType,
            String importNamespace,
            String originalFilename,
            long declaredSizeBytes,
            String inputSha256,
            Instant uploadExpiresAt,
            String status,
            int totalRows,
            int successRows,
            int failedRows,
            int skippedRows,
            Instant confirmedAt,
            Instant finishedAt,
            String failureCode,
            Instant createdAt,
            Instant updatedAt) {}

    public record ImportRowIssue(String field, String message, String hint) {}

    public record ImportJobRowView(
            UUID jobId,
            int rowNumber,
            String externalKey,
            String status,
            UUID resultContentItemId,
            String errors,
            Instant processedAt,
            Map<String, Object> preview,
            List<ImportReviewItem> reviewItems,
            List<ImportRowIssue> publishIssues) {
        public ImportJobRowView(
                UUID jobId,
                int rowNumber,
                String externalKey,
                String status,
                UUID resultContentItemId,
                String errors,
                Instant processedAt,
                Map<String, Object> preview,
                List<ImportReviewItem> reviewItems) {
            this(
                    jobId,
                    rowNumber,
                    externalKey,
                    status,
                    resultContentItemId,
                    errors,
                    processedAt,
                    preview,
                    reviewItems,
                    List.of());
        }
    }

    public record ImportReviewItem(
            UUID itemId,
            String contentType,
            String title,
            String status,
            Map<String, Object> data) {
        public ImportReviewItem(UUID itemId, String status, Map<String, Object> data) {
            this(itemId, null, null, status, data);
        }
    }

    public enum ImportReviewAction {
        SUBMIT,
        APPROVE,
        PUBLISH
    }

    public BundleResult reviewImportJob(UUID jobId, UUID actorId, ImportReviewAction action) {
        return events.request(reply -> new AdminReviewImportJob(jobId, actorId, action, reply));
    }

    public record AdminReviewImportJob(
            UUID jobId, UUID actorId, ImportReviewAction action, EventReply<BundleResult> reply) {}

    public record CreateImportJobResult(boolean isReplay, ImportJobView job) {}

    public record ConfirmImportJobResult(
            UUID jobId,
            String status,
            int totalRows,
            int successRows,
            int failedRows,
            int skippedRows) {}

    public record AdminCreateImportJob(
            UUID actorId,
            UUID requestId,
            String module,
            String namespace,
            String originalFilename,
            byte[] fileBytes,
            UUID sourceId,
            UUID defaultTopicId,
            EventReply<CreateImportJobResult> reply) {
        public AdminCreateImportJob(
                UUID actorId,
                UUID requestId,
                String module,
                String namespace,
                String originalFilename,
                byte[] fileBytes,
                UUID sourceId,
                EventReply<CreateImportJobResult> reply) {
            this(
                    actorId,
                    requestId,
                    module,
                    namespace,
                    originalFilename,
                    fileBytes,
                    sourceId,
                    null,
                    reply);
        }

        public AdminCreateImportJob(
                UUID actorId,
                UUID requestId,
                String module,
                String namespace,
                String originalFilename,
                byte[] fileBytes,
                EventReply<CreateImportJobResult> reply) {
            this(
                    actorId,
                    requestId,
                    module,
                    namespace,
                    originalFilename,
                    fileBytes,
                    null,
                    null,
                    reply);
        }
    }

    public record AdminGetImportJob(UUID actorId, UUID jobId, EventReply<ImportJobView> reply) {}

    public record AdminGetImportJobRows(
            UUID actorId,
            UUID jobId,
            String status,
            Pageable pageable,
            EventReply<PageResponse<ImportJobRowView>> reply) {}

    public record AdminConfirmImportJob(
            UUID actorId, UUID jobId, EventReply<ConfirmImportJobResult> reply) {}

    public record GroupedQuestionCheckRequested(UUID questionId, EventReply<Boolean> reply) {}

    public void setAiProcessingPermission(UUID id, boolean allowed, String reason, UUID actorId) {
        events.<Boolean>request(
                reply -> new AdminSetAiPermission(id, allowed, reason, actorId, reply));
    }

    public record AdminSetAiPermission(
            UUID id, boolean allowed, String reason, UUID actorId, EventReply<Boolean> reply) {}

    public void contentFirstPublished(ContentFirstPublished event) {
        events.publish(event);
    }

    public record ContentFirstPublished(
            UUID itemId, UUID revisionId, String contentType, String title, String category) {}

    public boolean lockPublishedForNotification(UUID itemId, String contentType) {
        return events.request(
                reply -> new NotificationPublicationRequested(itemId, contentType, reply));
    }

    public record NotificationPublicationRequested(
            UUID itemId, String contentType, EventReply<Boolean> reply) {}

    public ContentAnalytics getContentAnalytics() {
        return events.request(reply -> new AdminGetContentAnalytics(reply));
    }

    public record ContentCount(String key, long count) {}

    public record ContentAnalytics(
            long totalActiveItems,
            long publishedItems,
            long inReviewItems,
            long draftItems,
            long archivedItems,
            List<ContentCount> typeBreakdown,
            List<ContentCount> statusBreakdown) {
        public ContentAnalytics {
            typeBreakdown = List.copyOf(typeBreakdown);
            statusBreakdown = List.copyOf(statusBreakdown);
        }
    }

    public record AdminGetContentAnalytics(EventReply<ContentAnalytics> reply) {}
}
