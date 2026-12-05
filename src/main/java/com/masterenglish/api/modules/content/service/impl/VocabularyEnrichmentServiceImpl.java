package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.common.validation.NoHtmlValidator;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.entity.ContentSourceLink;
import com.masterenglish.api.modules.content.entity.MediaAsset;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceLinkRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import com.masterenglish.api.modules.content.service.PronunciationService;
import com.masterenglish.api.modules.content.service.VocabularyEnrichmentService;
import com.masterenglish.api.modules.content.service.impl.VocabularyEnrichmentManifest.DictionarySourceSpec;
import com.masterenglish.api.modules.content.service.impl.VocabularyEnrichmentManifest.EntrySpec;
import com.masterenglish.api.modules.content.service.impl.VocabularyEnrichmentManifest.Manifest;
import com.masterenglish.api.modules.content.service.impl.VocabularyEnrichmentManifest.SenseSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Slf4j
@Service
public class VocabularyEnrichmentServiceImpl implements VocabularyEnrichmentService {

    private static final int MAX_AUDIO_BYTES = 20 * 1024 * 1024;

    private final ObjectProvider<PronunciationStorage> storageProvider;
    private final ContentItemRepository itemRepository;
    private final ContentRevisionRepository revisionRepository;
    private final ContentSourceLinkRepository sourceLinkRepository;
    private final ContentSourceRepository sourceRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final ContentSnapshots snapshots;
    private final ContentAuthoringService authoring;
    private final PronunciationService pronunciation;
    private final IdentityEvents identity;
    private final ObjectMapper mapper;
    private final TransactionTemplate transactionTemplate;
    private final Environment environment;

    public VocabularyEnrichmentServiceImpl(
            ObjectProvider<PronunciationStorage> storageProvider,
            ContentItemRepository itemRepository,
            ContentRevisionRepository revisionRepository,
            ContentSourceLinkRepository sourceLinkRepository,
            ContentSourceRepository sourceRepository,
            MediaAssetRepository mediaAssetRepository,
            ContentSnapshots snapshots,
            ContentAuthoringService authoring,
            PronunciationService pronunciation,
            IdentityEvents identity,
            ObjectMapper mapper,
            TransactionTemplate transactionTemplate,
            Environment environment) {
        this.storageProvider = storageProvider;
        this.itemRepository = itemRepository;
        this.revisionRepository = revisionRepository;
        this.sourceLinkRepository = sourceLinkRepository;
        this.sourceRepository = sourceRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.snapshots = snapshots;
        this.authoring = authoring;
        this.pronunciation = pronunciation;
        this.identity = identity;
        this.mapper = mapper;
        this.transactionTemplate = transactionTemplate;
        this.environment = environment;
    }

    @Override
    public RunReport dryRun(Path manifestPath) throws IOException {
        Manifest manifest = VocabularyEnrichmentManifest.read(manifestPath, mapper);
        String dbName = currentDatabase();
        PronunciationStorage storage = storageProvider.getIfAvailable();
        String bucket = storage != null ? storage.bucket() : null;
        logTarget("dry-run", dbName, bucket, manifest);

        List<EntryReport> reports = new ArrayList<>(manifest.entries().size());
        Set<String> seenKeys = new HashSet<>();
        int actionCount = 0;
        int completeCount = 0;
        int issueCount = 0;

        for (EntrySpec entry : manifest.entries()) {
            Evaluation eval = evaluateEntry(manifest, entry, bucket, seenKeys);
            reports.add(eval.report());
            switch (eval.report().status()) {
                case READY_TO_UPDATE -> actionCount++;
                case ALREADY_COMPLETE -> completeCount++;
                default -> issueCount++;
            }
        }
        return new RunReport(
                "dry-run",
                dbName,
                bucket != null ? bucket : "DISABLED",
                manifest.namespace(),
                reports.size(),
                actionCount,
                completeCount,
                issueCount,
                List.copyOf(reports));
    }

    @Override
    public RunReport apply(Path manifestPath, String actorEmail, String reviewerEmail)
            throws IOException {
        Manifest manifest = VocabularyEnrichmentManifest.read(manifestPath, mapper);
        String dbName = currentDatabase();
        PronunciationStorage storage = requireSafeWriteStorage(manifest);
        String bucket = storage != null ? storage.bucket() : null;
        logTarget("apply", dbName, bucket, manifest);

        UUID actorId = identity.resolveContentAdmin(actorEmail);
        UUID reviewerId =
                (reviewerEmail != null && !reviewerEmail.isBlank())
                        ? identity.resolveContentAdmin(reviewerEmail)
                        : actorId;
        if (actorId.equals(reviewerId) && !identity.isSystemAdmin(reviewerId)) {
            throw new IllegalArgumentException(
                    "Cần truyền --app.vocabulary.enrich.reviewer-email khác người nhập hoặc dùng"
                            + " tài khoản có quyền SYSTEM_ADMIN để duyệt revision.");
        }

        Sources ensuredSources = ensureSources(manifest, actorId);

        List<EntryReport> reports = new ArrayList<>(manifest.entries().size());
        Set<String> seenKeys = new HashSet<>();
        int updatedCount = 0;
        int completeCount = 0;
        int issueCount = 0;

        for (EntrySpec entry : manifest.entries()) {
            Evaluation eval = evaluateEntry(manifest, entry, bucket, seenKeys);
            EntryStatus status = eval.report().status();
            if (status == EntryStatus.ALREADY_COMPLETE) {
                reports.add(eval.report());
                completeCount++;
                continue;
            }
            if (status != EntryStatus.READY_TO_UPDATE) {
                reports.add(eval.report());
                issueCount++;
                continue;
            }
            try {
                EntryReport applied =
                        applySingleEntry(
                                manifest,
                                entry,
                                eval,
                                storage,
                                ensuredSources,
                                actorId,
                                reviewerId);
                reports.add(applied);
                updatedCount++;
            } catch (Exception ex) {
                log.warn(
                        "Failed enriching externalKey={}: {}",
                        entry.externalKey(),
                        ex.getMessage());
                reports.add(
                        new EntryReport(
                                entry.externalKey(),
                                entry.lemma(),
                                EntryStatus.FAILED,
                                eval.item().getId(),
                                eval.baseRevision().getId(),
                                null,
                                null,
                                entry.sha256(),
                                ex.getMessage()));
                issueCount++;
            }
        }

        return new RunReport(
                "apply",
                dbName,
                bucket != null ? bucket : "DISABLED",
                manifest.namespace(),
                reports.size(),
                updatedCount,
                completeCount,
                issueCount,
                List.copyOf(reports));
    }

    private Evaluation evaluateEntry(
            Manifest manifest, EntrySpec entry, String bucket, Set<String> seenKeys) {
        if (!seenKeys.add(entry.externalKey())) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.DUPLICATE_KEY,
                    null,
                    null,
                    "Trùng externalKey trong manifest.");
        }

        Optional<ContentItem> itemOpt =
                itemRepository.findByImportNamespaceAndExternalKey(
                        manifest.namespace(), entry.externalKey());
        if (itemOpt.isEmpty()) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.MISSING_KEY,
                    null,
                    null,
                    "Không tìm thấy từ trong namespace '" + manifest.namespace() + "'.");
        }

        ContentItem item = itemOpt.get();
        if (!"WORD".equals(item.getContentType()) || !item.allowsRevisionChanges()) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.DRAFT_CONFLICT,
                    item,
                    null,
                    "Mục không phải WORD hoặc đã bị lưu trữ/thu hồi.");
        }

        if (item.getPublishedRevisionId() == null) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.DRAFT_CONFLICT,
                    item,
                    null,
                    "Từ chưa có revision đã xuất bản.");
        }

        if (revisionRepository.existsByContentItemIdAndStatusNot(item.getId(), "PUBLISHED")) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.DRAFT_CONFLICT,
                    item,
                    null,
                    "Đang có bản nháp hoặc bản chờ duyệt chưa kết thúc.");
        }

        ContentRevision baseRevision =
                revisionRepository.findById(item.getPublishedRevisionId()).orElse(null);
        if (baseRevision == null) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.DRAFT_CONFLICT,
                    item,
                    null,
                    "Không đọc được revision đang xuất bản.");
        }

        JsonNode data = snapshots.data(baseRevision.getSnapshot());
        String currentLemma = data.path("lemma").asText("");
        if (!currentLemma.equals(entry.lemma())) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.LEMMA_MISMATCH,
                    item,
                    baseRevision,
                    "Lemma DB ('" + currentLemma + "') khác manifest ('" + entry.lemma() + "').");
        }

        if (entry.ipa() != null && NoHtmlValidator.containsHtmlOrControlChars(entry.ipa())) {
            return Evaluation.issue(
                    entry,
                    EntryStatus.INVALID_SENSE,
                    item,
                    baseRevision,
                    "IPA chứa ký tự HTML hoặc ký tự điều khiển không hợp lệ.");
        }

        ObjectNode updatedData = ((ObjectNode) data).deepCopy();
        boolean textChanged = false;
        if (entry.ipa() != null && !entry.ipa().equals(data.path("ipa").asText(""))) {
            updatedData.put("ipa", entry.ipa());
            textChanged = true;
        }

        ArrayNode sensesNode =
                updatedData.path("senses").isArray()
                        ? (ArrayNode) updatedData.path("senses")
                        : null;
        if (!entry.senses().isEmpty()) {
            if (sensesNode == null || sensesNode.isEmpty()) {
                return Evaluation.issue(
                        entry,
                        EntryStatus.INVALID_SENSE,
                        item,
                        baseRevision,
                        "Revision DB không có mảng senses.");
            }
            for (SenseSpec spec : entry.senses()) {
                if (spec.definitionEn() != null
                        && NoHtmlValidator.containsHtmlOrControlChars(spec.definitionEn())) {
                    return Evaluation.issue(
                            entry,
                            EntryStatus.INVALID_SENSE,
                            item,
                            baseRevision,
                            "definitionEn chứa thẻ HTML hoặc ký tự điều khiển.");
                }
                ObjectNode matched = matchSense(sensesNode, spec);
                if (matched == null) {
                    return Evaluation.issue(
                            entry,
                            EntryStatus.INVALID_SENSE,
                            item,
                            baseRevision,
                            "Không khớp được sense (senseNo="
                                    + spec.senseNo()
                                    + ", pos="
                                    + spec.partOfSpeech()
                                    + ").");
                }
                if (spec.definitionEn() != null
                        && !spec.definitionEn().equals(matched.path("definition_en").asText(""))) {
                    matched.put("definition_en", spec.definitionEn());
                    textChanged = true;
                }
            }
        }

        if (entry.audioFile() != null) {
            String audioError = validateLocalAudio(entry);
            if (audioError != null) {
                return Evaluation.issue(
                        entry, EntryStatus.INVALID_AUDIO, item, baseRevision, audioError);
            }
        }

        boolean audioNeedsUpdate =
                entry.audioFile() != null
                        && !hasMatchingAudio(
                                item.getId(),
                                baseRevision.getId(),
                                data,
                                manifest,
                                bucket,
                                entry.sha256());

        if (!textChanged && !audioNeedsUpdate) {
            return new Evaluation(
                    new EntryReport(
                            entry.externalKey(),
                            entry.lemma(),
                            EntryStatus.ALREADY_COMPLETE,
                            item.getId(),
                            baseRevision.getId(),
                            null,
                            null,
                            entry.sha256(),
                            "Đã đủ IPA, giải thích tiếng Anh và audio khớp checksum."),
                    item,
                    baseRevision,
                    updatedData);
        }

        String detail =
                "Cần cập nhật:"
                        + (textChanged ? " văn bản (IPA/giải thích)" : "")
                        + (audioNeedsUpdate ? " audio MP3" : "");
        return new Evaluation(
                new EntryReport(
                        entry.externalKey(),
                        entry.lemma(),
                        EntryStatus.READY_TO_UPDATE,
                        item.getId(),
                        baseRevision.getId(),
                        null,
                        null,
                        entry.sha256(),
                        detail.strip()),
                item,
                baseRevision,
                updatedData);
    }

    private EntryReport applySingleEntry(
            Manifest manifest,
            EntrySpec entry,
            Evaluation eval,
            PronunciationStorage storage,
            Sources ensuredSources,
            UUID actorId,
            UUID reviewerId)
            throws IOException {
        UUID uploadedAssetId = null;
        if (entry.audioFile() != null) {
            if (storage == null) {
                throw new IllegalStateException("R2 / MinIO storage chưa được bật để upload MP3.");
            }
            String key =
                    "pronunciation/"
                            + manifest.locale()
                            + "/"
                            + manifest.voiceId()
                            + "/"
                            + entry.sha256()
                            + ".mp3";
            long size = Files.size(entry.audioFile());
            PronunciationManifestReader.verifyAudio(entry.audioFile(), size, entry.sha256());
            if (!storage.existsWithChecksum(key, entry.sha256())) {
                storage.put(key, entry.audioFile(), entry.sha256());
            }
            uploadedAssetId = stableId("vocab-enrich:" + storage.bucket() + ":" + key);
            eval.updatedData().put("audio_media_id", uploadedAssetId.toString());
        }

        UUID finalAssetId = uploadedAssetId;
        UUID newRevisionId =
                transactionTemplate.execute(
                        status -> {
                            ContentItem item = eval.item();
                            ContentRevision baseRev = eval.baseRevision();
                            if (finalAssetId != null && entry.audioFile() != null) {
                                String key =
                                        "pronunciation/"
                                                + manifest.locale()
                                                + "/"
                                                + manifest.voiceId()
                                                + "/"
                                                + entry.sha256()
                                                + ".mp3";
                                long size;
                                try {
                                    size = Files.size(entry.audioFile());
                                } catch (IOException ex) {
                                    throw new IllegalStateException(ex);
                                }
                                revisionRepository.insertAsset(
                                        finalAssetId,
                                        storage.bucket(),
                                        key,
                                        entry.audioFile().getFileName().toString(),
                                        size,
                                        entry.durationMs(),
                                        entry.sha256(),
                                        ensuredSources.piperSourceId(),
                                        actorId);
                            }

                            Set<UUID> sourceIds = new LinkedHashSet<>();
                            for (ContentSourceLink link :
                                    sourceLinkRepository.findByIdRevisionId(baseRev.getId())) {
                                sourceIds.add(link.getId().getSourceId());
                            }
                            if (ensuredSources.dictionarySourceId() != null) {
                                sourceIds.add(ensuredSources.dictionarySourceId());
                            }
                            if (finalAssetId != null && ensuredSources.piperSourceId() != null) {
                                sourceIds.add(ensuredSources.piperSourceId());
                            }

                            String summary =
                                    "Bo sung IPA, giai thich tieng Anh va phat am ("
                                            + manifest.locale()
                                            + ")";
                            var draft =
                                    authoring.createRevisionFromPublished(
                                            item.getId(),
                                            baseRev.getId(),
                                            item.getVersion(),
                                            summary,
                                            actorId);
                            var updated =
                                    authoring.updateDraft(
                                            draft.getId(),
                                            draft.getVersion(),
                                            eval.updatedData(),
                                            List.copyOf(sourceIds),
                                            summary,
                                            actorId);
                            authoring.submitForReview(updated.getId(), actorId);
                            authoring.approve(
                                    updated.getId(),
                                    reviewerId,
                                    "Duyet bo sung tu vung " + manifest.namespace());
                            var published = authoring.publish(updated.getId(), reviewerId);
                            if (finalAssetId != null
                                    && pronunciation.audioUrl(item.getId(), published.getId())
                                            == null) {
                                throw new IllegalStateException(
                                        "Audio không phát được sau khi xuất bản revision mới.");
                            }
                            return published.getId();
                        });

        return new EntryReport(
                entry.externalKey(),
                entry.lemma(),
                EntryStatus.UPDATED,
                eval.item().getId(),
                eval.baseRevision().getId(),
                newRevisionId,
                finalAssetId,
                entry.sha256(),
                "Đã tạo và xuất bản revision mới.");
    }

    private boolean hasMatchingAudio(
            UUID wordId,
            UUID revisionId,
            JsonNode data,
            Manifest manifest,
            String bucket,
            String expectedSha256) {
        if (bucket == null || expectedSha256 == null) {
            return false;
        }
        if (data.hasNonNull("audio_media_id")) {
            try {
                UUID mediaId = UUID.fromString(data.path("audio_media_id").asText().strip());
                Optional<MediaAsset> asset = mediaAssetRepository.findById(mediaId);
                if (asset.isPresent()
                        && bucket.equals(asset.get().getBucket())
                        && expectedSha256.equals(asset.get().getChecksumSha256())
                        && "READY".equals(asset.get().getStatus())
                        && asset.get().getDeletionStartedAt() == null) {
                    return true;
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        return revisionRepository.bindingMatches(
                wordId, revisionId, manifest.locale(), manifest.voiceId(), bucket, expectedSha256);
    }

    private static ObjectNode matchSense(ArrayNode sensesNode, SenseSpec spec) {
        if (spec.senseNo() != null) {
            for (JsonNode s : sensesNode) {
                if (s instanceof ObjectNode obj && s.path("sense_no").asInt(-1) == spec.senseNo()) {
                    return obj;
                }
            }
            return null;
        }
        List<ObjectNode> matches = new ArrayList<>();
        for (JsonNode s : sensesNode) {
            if (!(s instanceof ObjectNode obj)) {
                continue;
            }
            boolean posOk =
                    spec.partOfSpeech() == null
                            || spec.partOfSpeech()
                                    .equalsIgnoreCase(s.path("part_of_speech").asText(""));
            boolean meaningOk =
                    spec.meaningVi() == null
                            || spec.meaningVi().equals(s.path("meaning_vi").asText("").strip());
            if (posOk && meaningOk) {
                matches.add(obj);
            }
        }
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private static String validateLocalAudio(EntrySpec entry) {
        try {
            Path file = entry.audioFile();
            if (!Files.isRegularFile(file)) {
                return "Không tìm thấy tệp MP3: " + file.getFileName();
            }
            long size = Files.size(file);
            if (entry.durationMs() == null
                    || entry.durationMs() < 100
                    || entry.durationMs() > 30000) {
                return "durationMs không hợp lệ (cần 100..30000 ms).";
            }
            if (entry.sha256() == null) {
                return "Thiếu sha256 cho tệp audio.";
            }
            if (size < 128 || size > MAX_AUDIO_BYTES) {
                return "Kích thước tệp MP3 ngoài ngưỡng 128B..20MiB.";
            }
            PronunciationManifestReader.verifyAudio(file, size, entry.sha256());
            return null;
        } catch (Exception ex) {
            return ex.getMessage();
        }
    }

    private PronunciationStorage requireSafeWriteStorage(Manifest manifest) {
        boolean needsAudio = manifest.entries().stream().anyMatch(e -> e.audioFile() != null);
        PronunciationStorage storage = storageProvider.getIfAvailable();
        if (!needsAudio) {
            if (storage != null) {
                guardBucketSafety(storage.bucket());
            }
            return storage;
        }
        if (storage == null) {
            throw new IllegalStateException(
                    "R2 / MinIO media storage chưa bật (R2_ENABLED=true) để upload audio.");
        }
        guardBucketSafety(storage.bucket());
        return storage;
    }

    private void guardBucketSafety(String bucket) {
        String lower = bucket.toLowerCase(Locale.ROOT);
        if (lower.contains("backup")) {
            throw new IllegalStateException("Từ chối ghi vào bucket backup: " + bucket);
        }
        if (environment.acceptsProfiles(Profiles.of("local"))
                && (lower.contains("production")
                        || lower.contains("-prod")
                        || lower.endsWith("prod"))) {
            throw new IllegalStateException(
                    "Profile local bị chặn ghi vào bucket production: " + bucket);
        }
    }

    private Sources ensureSources(Manifest manifest, UUID actorId) {
        return transactionTemplate.execute(
                status -> {
                    UUID piperId = null;
                    boolean hasAudio =
                            manifest.entries().stream().anyMatch(e -> e.audioFile() != null);
                    if (hasAudio) {
                        if (manifest.modelSha256() == null
                                || manifest.sourceUrl() == null
                                || manifest.licenseCode() == null
                                || manifest.attribution() == null) {
                            throw new IllegalArgumentException(
                                    "Manifest có audio cần đủ modelSha256, sourceUrl, licenseCode,"
                                            + " attribution.");
                        }
                        piperId =
                                stableId(
                                        "pronunciation-source:"
                                                + manifest.voiceId()
                                                + ":"
                                                + manifest.modelSha256());
                        ensureSourceExists(
                                piperId,
                                "Piper synthetic pronunciation: " + manifest.voiceId(),
                                "EXTERNAL",
                                manifest.sourceUrl(),
                                "Piper / Bryce Beattie / LibriVox",
                                manifest.licenseCode(),
                                manifest.sourceUrl(),
                                manifest.attribution(),
                                "Generated locally from Piper model "
                                        + manifest.voiceId()
                                        + ". "
                                        + manifest.attribution(),
                                actorId);
                    }
                    UUID dictId = null;
                    DictionarySourceSpec dict = manifest.dictionarySource();
                    if (dict != null) {
                        dictId =
                                stableId(
                                        "vocab-dict-source:"
                                                + dict.title()
                                                + ":"
                                                + (dict.licenseCode() != null
                                                        ? dict.licenseCode()
                                                        : dict.permissionNote()));
                        ensureSourceExists(
                                dictId,
                                dict.title(),
                                dict.sourceType(),
                                dict.sourceUrl(),
                                dict.author(),
                                dict.licenseCode(),
                                dict.sourceUrl(),
                                dict.attribution(),
                                dict.permissionNote(),
                                actorId);
                    }
                    return new Sources(piperId, dictId);
                });
    }

    private void ensureSourceExists(
            UUID sourceId,
            String title,
            String sourceType,
            String sourceUrl,
            String author,
            String licenseCode,
            String licenseUrl,
            String attribution,
            String permissionNote,
            UUID actorId) {
        Optional<ContentSource> existing = sourceRepository.findById(sourceId);
        if (existing.isPresent()) {
            if (!existing.get().availableForPublication()) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Nguồn trích dẫn không ở trạng thái ACTIVE/hợp lệ để xuất bản: " + title);
            }
            return;
        }
        authoring.createSource(
                sourceId,
                title,
                sourceType,
                sourceUrl,
                author,
                licenseCode,
                licenseUrl,
                attribution,
                permissionNote,
                actorId);
    }

    private String currentDatabase() {
        try {
            return revisionRepository.currentDatabaseName();
        } catch (Exception ex) {
            return "unknown";
        }
    }

    private void logTarget(String mode, String dbName, String bucket, Manifest manifest) {
        log.info(
                "VOCAB_ENRICH target mode={} db={} profiles={} bucket={} endpoint={} namespace={}"
                        + " entries={}",
                mode,
                dbName,
                Arrays.toString(environment.getActiveProfiles()),
                bucket != null ? bucket : "DISABLED",
                environment.getProperty("app.storage.r2.endpoint", "NONE"),
                manifest.namespace(),
                manifest.entries().size());
    }

    private static UUID stableId(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private record Sources(UUID piperSourceId, UUID dictionarySourceId) {}

    private record Evaluation(
            EntryReport report,
            ContentItem item,
            ContentRevision baseRevision,
            ObjectNode updatedData) {
        static Evaluation issue(
                EntrySpec entry,
                EntryStatus status,
                ContentItem item,
                ContentRevision baseRev,
                String detail) {
            return new Evaluation(
                    new EntryReport(
                            entry.externalKey(),
                            entry.lemma(),
                            status,
                            item != null ? item.getId() : null,
                            baseRev != null ? baseRev.getId() : null,
                            null,
                            null,
                            entry.sha256(),
                            detail),
                    item,
                    baseRev,
                    null);
        }
    }
}
