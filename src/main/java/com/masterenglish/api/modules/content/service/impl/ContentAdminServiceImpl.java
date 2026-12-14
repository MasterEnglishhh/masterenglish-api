package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.api.SearchPatterns;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.AdminSource;
import com.masterenglish.api.common.events.ContentEvents.AuditEntry;
import com.masterenglish.api.common.events.ContentEvents.DeckDraft;
import com.masterenglish.api.common.events.ContentEvents.DraftEdit;
import com.masterenglish.api.common.events.ContentEvents.GrammarDraft;
import com.masterenglish.api.common.events.ContentEvents.ItemDetailView;
import com.masterenglish.api.common.events.ContentEvents.ItemView;
import com.masterenglish.api.common.events.ContentEvents.QuestionDraft;
import com.masterenglish.api.common.events.ContentEvents.RevisionClone;
import com.masterenglish.api.common.events.ContentEvents.RevisionHistoryView;
import com.masterenglish.api.common.events.ContentEvents.RevisionView;
import com.masterenglish.api.common.events.ContentEvents.SourceView;
import com.masterenglish.api.common.events.ContentEvents.UpdateSource;
import com.masterenglish.api.common.events.ContentEvents.ValidationView;
import com.masterenglish.api.common.events.ContentEvents.WordDraft;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.modules.content.dto.response.ContentRevisionResponse;
import com.masterenglish.api.modules.content.dto.response.ValidationResult;
import com.masterenglish.api.modules.content.entity.AuditLog;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.entity.StoragePool;
import com.masterenglish.api.modules.content.repository.AuditLogRepository;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceLinkRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.repository.RevisionMediaRefRepository;
import com.masterenglish.api.modules.content.repository.StoragePoolRepository;
import com.masterenglish.api.modules.content.service.ContentAdminService;
import com.masterenglish.api.modules.content.service.ContentAuthoringService;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class ContentAdminServiceImpl implements ContentAdminService {

    private final ContentAuthoringService authoringService;
    private final ContentItemRepository itemRepository;
    private final ContentRevisionRepository revisionRepository;
    private final ContentSourceRepository sourceRepository;
    private final ContentSourceLinkRepository sourceLinkRepository;
    private final AuditLogRepository auditLogRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final RevisionMediaRefRepository revisionMediaRefRepository;
    private final com.masterenglish.api.modules.content.repository.MediaUploadGrantRepository
            uploadGrantRepository;
    private final com.masterenglish.api.modules.content.service.MediaReservationService
            mediaReservationService;
    private final com.masterenglish.api.modules.content.service.MediaStagingService
            mediaStagingService;
    private final com.masterenglish.api.modules.content.service.MediaVerificationService
            mediaVerificationService;
    private final ContentSnapshots snapshots;
    private final ObjectMapper objectMapper;
    private final IdentityEvents identityEvents;
    private final Executor asyncExecutor;
    private StoragePoolRepository storagePoolRepository;

    @Autowired(required = false)
    void setStoragePoolRepository(StoragePoolRepository storagePoolRepository) {
        this.storagePoolRepository = storagePoolRepository;
    }

    public ContentAdminServiceImpl(
            ContentAuthoringService authoringService,
            ContentItemRepository itemRepository,
            ContentRevisionRepository revisionRepository,
            ContentSourceRepository sourceRepository,
            ContentSourceLinkRepository sourceLinkRepository,
            AuditLogRepository auditLogRepository,
            MediaAssetRepository mediaAssetRepository,
            RevisionMediaRefRepository revisionMediaRefRepository,
            com.masterenglish.api.modules.content.repository.MediaUploadGrantRepository
                    uploadGrantRepository,
            com.masterenglish.api.modules.content.service.MediaReservationService
                    mediaReservationService,
            com.masterenglish.api.modules.content.service.MediaStagingService mediaStagingService,
            com.masterenglish.api.modules.content.service.MediaVerificationService
                    mediaVerificationService,
            ContentSnapshots snapshots,
            ObjectMapper objectMapper,
            IdentityEvents identityEvents) {
        this(
                authoringService,
                itemRepository,
                revisionRepository,
                sourceRepository,
                sourceLinkRepository,
                auditLogRepository,
                mediaAssetRepository,
                revisionMediaRefRepository,
                uploadGrantRepository,
                mediaReservationService,
                mediaStagingService,
                mediaVerificationService,
                snapshots,
                objectMapper,
                identityEvents,
                null);
    }

    @Autowired
    public ContentAdminServiceImpl(
            ContentAuthoringService authoringService,
            ContentItemRepository itemRepository,
            ContentRevisionRepository revisionRepository,
            ContentSourceRepository sourceRepository,
            ContentSourceLinkRepository sourceLinkRepository,
            AuditLogRepository auditLogRepository,
            MediaAssetRepository mediaAssetRepository,
            RevisionMediaRefRepository revisionMediaRefRepository,
            com.masterenglish.api.modules.content.repository.MediaUploadGrantRepository
                    uploadGrantRepository,
            com.masterenglish.api.modules.content.service.MediaReservationService
                    mediaReservationService,
            com.masterenglish.api.modules.content.service.MediaStagingService mediaStagingService,
            com.masterenglish.api.modules.content.service.MediaVerificationService
                    mediaVerificationService,
            ContentSnapshots snapshots,
            ObjectMapper objectMapper,
            IdentityEvents identityEvents,
            @Qualifier("applicationVirtualExecutor") Executor asyncExecutor) {
        this.authoringService =
                Objects.requireNonNull(authoringService, "authoringService must not be null");
        this.itemRepository =
                Objects.requireNonNull(itemRepository, "itemRepository must not be null");
        this.revisionRepository =
                Objects.requireNonNull(revisionRepository, "revisionRepository must not be null");
        this.sourceRepository =
                Objects.requireNonNull(sourceRepository, "sourceRepository must not be null");
        this.sourceLinkRepository =
                Objects.requireNonNull(
                        sourceLinkRepository, "sourceLinkRepository must not be null");
        this.auditLogRepository =
                Objects.requireNonNull(auditLogRepository, "auditLogRepository must not be null");
        this.mediaAssetRepository =
                Objects.requireNonNull(
                        mediaAssetRepository, "mediaAssetRepository must not be null");
        this.revisionMediaRefRepository =
                Objects.requireNonNull(
                        revisionMediaRefRepository, "revisionMediaRefRepository must not be null");
        this.uploadGrantRepository =
                Objects.requireNonNull(
                        uploadGrantRepository, "uploadGrantRepository must not be null");
        this.mediaReservationService =
                Objects.requireNonNull(
                        mediaReservationService, "mediaReservationService must not be null");
        this.mediaStagingService =
                Objects.requireNonNull(mediaStagingService, "mediaStagingService must not be null");
        this.mediaVerificationService =
                Objects.requireNonNull(
                        mediaVerificationService, "mediaVerificationService must not be null");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.identityEvents =
                Objects.requireNonNull(identityEvents, "identityEvents must not be null");
        this.asyncExecutor = asyncExecutor;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ItemView> findContentItems(
            String search, String contentType, String status, Pageable pageable) {
        return findContentItems(null, search, contentType, status, pageable);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ItemView> findContentItems(
            String domain, String search, String contentType, String status, Pageable pageable) {
        String normDomain = normalizeDomain(domain);
        String normType = normalizeFilter(contentType);
        String searchFilter = search == null || search.isBlank() ? null : search.strip();

        if ("GRAMMAR".equals(normDomain)) {
            if (normType != null
                    && !"GRAMMAR_TOPIC".equals(normType)
                    && !"GRAMMAR_LESSON".equals(normType)) {
                return new PageResponse<>(
                        List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0, 0, false);
            }
        } else if ("VOCABULARY".equals(normDomain)) {
            if (normType != null && !"WORD".equals(normType) && !"DECK".equals(normType)) {
                return new PageResponse<>(
                        List.of(), pageable.getPageNumber(), pageable.getPageSize(), 0, 0, false);
            }
        }

        Page<ContentItem> itemsPage =
                itemRepository.findContentItems(
                        normDomain, normType, normalizeFilter(status), searchFilter, pageable);
        return new PageResponse<>(
                toItemViews(itemsPage.getContent()),
                itemsPage.getNumber(),
                itemsPage.getSize(),
                itemsPage.getTotalElements(),
                itemsPage.getTotalPages(),
                itemsPage.hasNext());
    }

    @Override
    @Transactional(readOnly = true)
    public List<ItemView> findContentItemsByIds(Set<UUID> ids) {
        return ids.isEmpty() ? List.of() : toItemViews(itemRepository.findAllById(ids));
    }

    private List<ItemView> toItemViews(List<ContentItem> items) {
        List<UUID> itemIds = items.stream().map(ContentItem::getId).toList();
        Map<UUID, ContentRevision> latestByItem = new HashMap<>();
        if (!itemIds.isEmpty()) {
            for (ContentRevision rev : revisionRepository.findLatestByContentItemIds(itemIds)) {
                latestByItem.put(rev.getContentItemId(), rev);
            }
        }
        Set<UUID> actorIds = new HashSet<>();
        items.forEach(item -> actorIds.add(item.getCreatedBy()));
        latestByItem.values().forEach(revision -> actorIds.add(revision.getReviewedBy()));
        var labels = userLabels(actorIds);
        List<ItemView> dtos = new ArrayList<>();

        for (ContentItem item : items) {
            ContentRevision latest = latestByItem.get(item.getId());

            String title = item.getContentType();
            String code =
                    item.getExternalKey() != null
                            ? item.getExternalKey()
                            : item.getContentType() + "-" + item.getId().toString().substring(0, 8);
            String itemStatus =
                    item.isArchived()
                            ? "ARCHIVED"
                            : (latest != null ? latest.getStatus() : "DRAFT");
            int versionNo = latest != null ? latest.getVersionNo() : 1;
            String summary =
                    latest != null && latest.getChangeSummary() != null
                            ? latest.getChangeSummary()
                            : "";
            String level = "B1";

            if (latest != null) {
                try {
                    JsonNode node = objectMapper.readTree(latest.getSnapshot());
                    if (node.has("data")) {
                        node = node.path("data");
                    }
                    if ("WORD".equals(item.getContentType())) {
                        title = node.path("lemma").asText(title);
                        if (node.has("senses")
                                && node.path("senses").isArray()
                                && !node.path("senses").isEmpty()) {
                            JsonNode firstSense = node.path("senses").get(0);
                            level = firstSense.path("cefr_level").asText("B1");
                            summary = firstSense.path("meaning_vi").asText(summary);
                        }
                    } else if ("DECK".equals(item.getContentType())) {
                        title = node.path("title").asText(title);
                        level = node.path("level").asText("B1");
                        summary = node.path("description").asText(summary);
                    } else if ("GRAMMAR_TOPIC".equals(item.getContentType())) {
                        title = node.path("name").asText(title);
                        level = node.path("difficulty").asText("BASIC");
                        summary = node.path("description").asText(summary);
                    } else if ("GRAMMAR_LESSON".equals(item.getContentType())) {
                        title = node.path("title").asText(title);
                        level = "BASIC";
                    } else if ("QUESTION".equals(item.getContentType())) {
                        title = partTitle(node, node.path("prompt").asText(code));
                        level = node.path("difficulty").asText("MEDIUM");
                        summary = node.path("explanation").asText(summary);
                    } else if ("QUESTION_GROUP".equals(item.getContentType())
                            || "PRACTICE_SET".equals(item.getContentType())) {
                        title = partTitle(node, node.path("title").asText(code));
                    }
                } catch (Exception ignored) {
                }
            }

            String module =
                    ("GRAMMAR_TOPIC".equals(item.getContentType())
                                    || "GRAMMAR_LESSON".equals(item.getContentType()))
                            ? "GRAMMAR"
                            : (("QUESTION".equals(item.getContentType())
                                            || "QUESTION_GROUP".equals(item.getContentType())
                                            || "PRACTICE_SET".equals(item.getContentType()))
                                    ? "PRACTICE"
                                    : "VOCABULARY");

            dtos.add(
                    new ItemView(
                            item.getId(),
                            title,
                            code,
                            module,
                            item.getContentType(),
                            itemStatus,
                            versionNo,
                            summary,
                            displayName(labels, item.getCreatedBy()),
                            latest != null && latest.getReviewedBy() != null
                                    ? displayName(labels, latest.getReviewedBy())
                                    : null,
                            latest != null ? latest.getUpdatedAt() : item.getUpdatedAt(),
                            level,
                            latest != null ? latest.getId() : null));
        }
        return dtos;
    }

    private static Map<String, Object> senseSnapshot(
            int senseNo, ContentEvents.WordSenseDraft draft) {
        Map<String, Object> sense = new HashMap<>();
        sense.put("id", UUID.randomUUID().toString());
        sense.put("sense_no", senseNo);
        sense.put("part_of_speech", draft.partOfSpeech().trim().toUpperCase());
        sense.put("cefr_level", draft.cefrLevel().trim().toUpperCase());
        sense.put("meaning_vi", draft.meaningVi().trim());
        if (draft.definitionEn() != null) {
            sense.put("definition_en", draft.definitionEn().trim());
        }
        List<Map<String, Object>> examples = new ArrayList<>();
        if (draft.examplesEn() != null) {
            for (int i = 0; i < draft.examplesEn().size(); i++) {
                String en = draft.examplesEn().get(i);
                String vi =
                        draft.examplesVi() != null && i < draft.examplesVi().size()
                                ? draft.examplesVi().get(i)
                                : null;
                if (en != null && !en.isBlank()) {
                    Map<String, Object> ex = new HashMap<>();
                    ex.put("id", UUID.randomUUID().toString());
                    ex.put("position", i + 1);
                    ex.put("example_en", en.trim());
                    if (vi != null) ex.put("example_vi", vi.trim());
                    examples.add(ex);
                }
            }
        }
        sense.put("examples", examples);
        return sense;
    }

    private static String partTitle(JsonNode data, String title) {
        int part = data.path("part_number").asInt(0);
        return part > 0 ? "Part " + part + " · " + title : title;
    }

    private static String normalizeDomain(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        if ("ALL".equals(normalized)) {
            return null;
        }
        if (!Set.of("GRAMMAR", "VOCABULARY", "PRACTICE").contains(normalized)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid domain: " + value);
        }
        return normalized;
    }

    @Override
    @Transactional(readOnly = true)
    public ItemDetailView getContentItemDetail(UUID itemId) {
        ContentItem item =
                itemRepository
                        .findById(itemId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Content item not found: " + itemId));

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        if (revisions.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "No revisions found for content item: " + itemId);
        }

        ContentRevision latest = revisions.get(0);
        JsonNode dataNode = snapshots.data(latest.getSnapshot());
        @SuppressWarnings("unchecked")
        Map<String, Object> dataMap =
                dataNode != null && dataNode.isObject()
                        ? objectMapper.convertValue(dataNode, Map.class)
                        : Map.of();

        List<UUID> sourceIds =
                sourceLinkRepository.findByIdRevisionId(latest.getId()).stream()
                        .map(link -> link.getId().getSourceId())
                        .toList();

        String status = item.isArchived() ? "ARCHIVED" : latest.getStatus();

        return new ItemDetailView(
                item.getId(),
                latest.getId(),
                item.getContentType(),
                status,
                latest.getVersionNo(),
                latest.getVersion(),
                item.getVersion(),
                dataMap,
                sourceIds,
                latest.getChangeSummary(),
                latest.getCreatedBy(),
                latest.getReviewedBy(),
                latest.getReviewedAt(),
                latest.getReviewNote(),
                latest.getPublishedAt(),
                item.getCreatedAt(),
                latest.getUpdatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<RevisionHistoryView> getRevisionHistory(UUID itemId, Pageable pageable) {
        if (!itemRepository.existsById(itemId)) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Content item not found: " + itemId);
        }

        Pageable sortedPageable =
                pageable.getSort().isSorted()
                        ? pageable
                        : PageRequest.of(
                                pageable.getPageNumber(),
                                pageable.getPageSize(),
                                Sort.by(Sort.Direction.DESC, "versionNo", "id"));

        Page<ContentRevision> page = revisionRepository.findByContentItemId(itemId, sortedPageable);

        List<UUID> revisionIds = page.getContent().stream().map(ContentRevision::getId).toList();
        Map<UUID, List<UUID>> sourceIdsByRevision = new HashMap<>();
        if (!revisionIds.isEmpty()) {
            for (var link : sourceLinkRepository.findByIdRevisionIdIn(revisionIds)) {
                sourceIdsByRevision
                        .computeIfAbsent(link.getId().getRevisionId(), ignored -> new ArrayList<>())
                        .add(link.getId().getSourceId());
            }
        }

        List<RevisionHistoryView> views = new ArrayList<>();
        for (ContentRevision rev : page.getContent()) {
            List<UUID> sourceIds = sourceIdsByRevision.getOrDefault(rev.getId(), List.of());
            views.add(
                    new RevisionHistoryView(
                            rev.getId(),
                            rev.getContentItemId(),
                            rev.getVersionNo(),
                            rev.getStatus(),
                            rev.getVersion(),
                            rev.getChangeSummary(),
                            sourceIds,
                            rev.getCreatedBy(),
                            rev.getReviewedBy(),
                            rev.getReviewedAt(),
                            rev.getReviewNote(),
                            rev.getPublishedAt(),
                            rev.getCreatedAt(),
                            rev.getUpdatedAt()));
        }

        return new PageResponse<>(
                views,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext());
    }

    private static String normalizeFilter(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.strip().toUpperCase(Locale.ROOT);
        return "ALL".equals(normalized) ? null : normalized;
    }

    @Override
    @Transactional
    public ItemView createWordDraft(WordDraft request, UUID actorId) {
        UUID itemId = UUID.randomUUID();

        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("lemma", request.lemma().trim());
        snapshot.put("language_code", "en");
        if (request.ipa() != null && !request.ipa().isBlank()) {
            snapshot.put("ipa", request.ipa().trim());
        }

        List<ContentEvents.WordSenseDraft> senses = new ArrayList<>();
        senses.add(
                new ContentEvents.WordSenseDraft(
                        request.partOfSpeech(),
                        request.cefrLevel(),
                        request.meaningVi(),
                        request.definitionEn(),
                        request.examplesEn(),
                        request.examplesVi()));
        if (request.extraSenses() != null) {
            senses.addAll(request.extraSenses());
        }
        List<Map<String, Object>> senseSnapshots = new ArrayList<>();
        for (ContentEvents.WordSenseDraft draft : senses) {
            senseSnapshots.add(senseSnapshot(senseSnapshots.size() + 1, draft));
        }
        snapshot.put("senses", senseSnapshots);

        String snapshotJson;
        try {
            snapshotJson = objectMapper.writeValueAsString(snapshot);
        } catch (Exception e) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Cannot serialize snapshot: " + e.getMessage());
        }

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        "WORD",
                        actorId,
                        "admin",
                        request.lemma().trim().toLowerCase(),
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới từ vựng",
                        request.sourceId());

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        return new ItemView(
                item.getId(),
                request.lemma().trim(),
                "WORD-" + request.lemma().trim().toLowerCase(),
                "VOCABULARY",
                "WORD",
                "DRAFT",
                1,
                request.meaningVi().trim(),
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                request.cefrLevel().trim().toUpperCase(),
                revId);
    }

    private List<Map<String, Object>> deckMembers(List<UUID> wordSenseIds) {
        List<Map<String, Object>> members = new ArrayList<>();
        if (wordSenseIds == null) {
            return members;
        }
        Set<UUID> seen = new HashSet<>();
        for (UUID senseId : wordSenseIds) {
            if (!seen.add(senseId)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Nghĩa từ bị chọn trùng: " + senseId);
            }
            var owner =
                    itemRepository
                            .findPublishedWordBySense("[{\"id\":\"" + senseId + "\"}]")
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    ErrorCode.VALIDATION_ERROR,
                                                    "Nghĩa từ chưa thuộc từ nào đã xuất bản: "
                                                            + senseId));
            Map<String, Object> member = new HashMap<>();
            member.put("word_id", owner.getWordId().toString());
            member.put("word_sense_id", senseId.toString());
            member.put("pinned_word_revision_id", owner.getRevisionId().toString());
            member.put("position", members.size() + 1);
            members.add(member);
        }
        return members;
    }

    @Override
    @Transactional
    public ItemView createDeckDraft(DeckDraft request, UUID actorId) {
        UUID itemId = UUID.randomUUID();
        Map<String, Object> snapshot = new HashMap<>();
        snapshot.put("title", request.title().trim());
        if (request.description() != null) {
            snapshot.put("description", request.description().trim());
        }
        if (request.level() != null) {
            snapshot.put("level", request.level().trim().toUpperCase());
        }
        snapshot.put("members", deckMembers(request.wordSenseIds()));

        String snapshotJson;
        try {
            snapshotJson = objectMapper.writeValueAsString(snapshot);
        } catch (Exception e) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Cannot serialize snapshot: " + e.getMessage());
        }

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        "DECK",
                        actorId,
                        "admin",
                        "deck-" + itemId.toString().substring(0, 8),
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới bộ Flashcard",
                        request.sourceId());

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        return new ItemView(
                item.getId(),
                request.title().trim(),
                "DECK-" + itemId.toString().substring(0, 8),
                "VOCABULARY",
                "DECK",
                "DRAFT",
                1,
                request.description() != null ? request.description().trim() : "",
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                request.level() != null ? request.level().trim().toUpperCase() : "B1",
                revId);
    }

    @Override
    @Transactional
    public ItemView createGrammarTopicDraft(GrammarDraft request, UUID actorId) {
        return createGrammarDraft("GRAMMAR_TOPIC", request, actorId);
    }

    @Override
    @Transactional
    public ItemView createGrammarLessonDraft(GrammarDraft request, UUID actorId) {
        return createGrammarDraft("GRAMMAR_LESSON", request, actorId);
    }

    @Override
    @Transactional
    public ItemView createQuestionDraft(QuestionDraft request, UUID actorId) {
        if (request == null || request.data() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data is required.");
        }
        JsonNode dataNode = objectMapper.valueToTree(request.data());
        if (!dataNode.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data must be a JSON object.");
        }
        if (dataNode.has("data")) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported snapshot field: data");
        }

        UUID itemId = UUID.randomUUID();
        String snapshotJson = dataNode.toString();

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        "QUESTION",
                        actorId,
                        null,
                        null,
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới QUESTION",
                        request.sourceIds());

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        String title = dataNode.path("prompt").asText("QUESTION");
        String level = dataNode.path("difficulty").asText("MEDIUM");
        String summary =
                dataNode.path("explanation")
                        .asText(request.changeSummary() != null ? request.changeSummary() : "");

        String code = "QUESTION-" + itemId.toString().substring(0, 8);
        return new ItemView(
                item.getId(),
                title,
                code,
                "PRACTICE",
                "QUESTION",
                "DRAFT",
                1,
                summary,
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                level,
                revId);
    }

    @Override
    @Transactional
    public ItemView createQuestionGroupDraft(
            ContentEvents.QuestionGroupDraft request, UUID actorId) {
        if (request == null || request.data() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data is required.");
        }
        JsonNode dataNode = objectMapper.valueToTree(request.data());
        if (!dataNode.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data must be a JSON object.");
        }
        if (dataNode.has("data")) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported snapshot field: data");
        }

        UUID itemId = UUID.randomUUID();
        // Câu con viết thẳng trong yêu cầu: tạo nhóm trước, mỗi câu con trỏ về nhóm
        com.fasterxml.jackson.databind.node.ObjectNode groupData = dataNode.deepCopy();
        JsonNode inlineChildren =
                dataNode.path("materials").path(0).has("material_key")
                                && dataNode.path("children").path(0).has("options")
                        ? groupData.remove("children")
                        : null;
        String snapshotJson = groupData.toString();

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        "QUESTION_GROUP",
                        actorId,
                        null,
                        null,
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới QUESTION_GROUP",
                        request.sourceIds());

        if (inlineChildren != null) {
            int position = 0;
            for (JsonNode child : inlineChildren) {
                if (!(child instanceof com.fasterxml.jackson.databind.node.ObjectNode object)) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR, "children must contain JSON objects.");
                }
                com.fasterxml.jackson.databind.node.ObjectNode data = object.deepCopy();
                data.remove(List.of("external_key", "source_id", "position"));
                data.putObject("group")
                        .put("group_id", itemId.toString())
                        .put("group_position", ++position);
                authoringService.createItemWithDraft(
                        UUID.randomUUID(),
                        "QUESTION",
                        actorId,
                        null,
                        null,
                        data.toString(),
                        "Câu con của nhóm " + dataNode.path("title").asText(),
                        request.sourceIds());
            }
        }

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        String title = dataNode.path("title").asText("QUESTION_GROUP");
        String code = "GROUP-" + itemId.toString().substring(0, 8);
        return new ItemView(
                item.getId(),
                title,
                code,
                "PRACTICE",
                "QUESTION_GROUP",
                "DRAFT",
                1,
                request.changeSummary() != null ? request.changeSummary() : "",
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                null,
                revId);
    }

    @Override
    @Transactional
    public ItemView createPracticeSetDraft(ContentEvents.PracticeSetDraft request, UUID actorId) {
        if (request == null || request.data() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data is required.");
        }
        JsonNode dataNode = objectMapper.valueToTree(request.data());
        if (!dataNode.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data must be a JSON object.");
        }
        if (dataNode.has("data")) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported snapshot field: data");
        }

        UUID itemId = UUID.randomUUID();
        String snapshotJson = dataNode.toString();

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        "PRACTICE_SET",
                        actorId,
                        null,
                        null,
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới PRACTICE_SET",
                        request.sourceIds());

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        String title = dataNode.path("title").asText("PRACTICE_SET");
        String code = "SET-" + itemId.toString().substring(0, 8);
        return new ItemView(
                item.getId(),
                title,
                code,
                "PRACTICE",
                "PRACTICE_SET",
                "DRAFT",
                1,
                request.changeSummary() != null ? request.changeSummary() : "",
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                null,
                revId);
    }

    private ItemView createGrammarDraft(String contentType, GrammarDraft request, UUID actorId) {
        if (request == null || request.data() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data is required.");
        }
        JsonNode dataNode = objectMapper.valueToTree(request.data());
        if (!dataNode.isObject()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "data must be a JSON object.");
        }
        if (dataNode.has("data")) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported snapshot field: data");
        }

        UUID itemId = UUID.randomUUID();
        String snapshotJson = dataNode.toString();

        var item =
                authoringService.createItemWithDraft(
                        itemId,
                        contentType,
                        actorId,
                        null,
                        null,
                        snapshotJson,
                        request.changeSummary() != null
                                ? request.changeSummary()
                                : "Tạo mới " + contentType,
                        request.sourceIds());

        List<ContentRevision> revisions =
                revisionRepository.findByContentItemIdOrderByVersionNoDesc(item.getId());
        UUID revId = revisions.isEmpty() ? null : revisions.get(0).getId();

        String title = contentType;
        String level = "BASIC";
        String summary = request.changeSummary() != null ? request.changeSummary() : "";
        if ("GRAMMAR_TOPIC".equals(contentType)) {
            title = dataNode.path("name").asText(title);
            level = dataNode.path("difficulty").asText("BASIC");
            summary = dataNode.path("description").asText(summary);
        } else if ("GRAMMAR_LESSON".equals(contentType)) {
            title = dataNode.path("title").asText(title);
        }

        String code = contentType + "-" + itemId.toString().substring(0, 8);
        return new ItemView(
                item.getId(),
                title,
                code,
                "GRAMMAR",
                contentType,
                "DRAFT",
                1,
                summary,
                displayName(userLabels(Set.of(actorId)), actorId),
                null,
                item.getCreatedAt(),
                level,
                revId);
    }

    @Override
    @Transactional
    public RevisionView updateDraftRevision(DraftEdit request, UUID actorId) {
        JsonNode dataNode =
                request.data() != null ? objectMapper.valueToTree(request.data()) : null;
        var revision =
                authoringService.updateDraft(
                        request.revisionId(),
                        request.expectedVersion(),
                        dataNode,
                        request.sourceIds(),
                        request.changeSummary(),
                        actorId);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public RevisionView createRevisionFromPublished(RevisionClone request, UUID actorId) {
        var revision =
                authoringService.createRevisionFromPublished(
                        request.itemId(),
                        request.baseRevisionId(),
                        request.expectedItemVersion(),
                        request.changeSummary(),
                        actorId);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public ValidationView validateRevision(UUID revisionId) {
        ValidationResult result = authoringService.validateRevision(revisionId);
        return new ValidationView(result.valid(), result.errors());
    }

    @Override
    @Transactional
    public RevisionView submitRevision(UUID revisionId, UUID actorId) {
        var revision = authoringService.submitForReview(revisionId, actorId);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public RevisionView approveRevision(UUID revisionId, String reviewNote, UUID actorId) {
        String note = reviewNote != null && !reviewNote.isBlank() ? reviewNote : "Approved";
        var revision = authoringService.approve(revisionId, actorId, note);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public RevisionView rejectRevision(UUID revisionId, String reviewNote, UUID actorId) {
        String note =
                reviewNote != null && !reviewNote.isBlank() ? reviewNote : "Yêu cầu chỉnh sửa";
        var revision = authoringService.reject(revisionId, actorId, note);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public RevisionView publishRevision(UUID revisionId, UUID actorId) {
        var revision = authoringService.publish(revisionId, actorId);
        return toRevisionDto(revision);
    }

    @Override
    @Transactional
    public void archiveContentItem(UUID itemId, String reason, UUID actorId) {
        authoringService.archiveItem(itemId, reason, actorId);
    }

    @Override
    @Transactional
    public void unpublishContentItem(UUID itemId, String reason, UUID actorId) {
        authoringService.unpublishItem(itemId, reason, actorId);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<SourceView> findSources(String search, Pageable pageable) {
        String cleanSearch = search == null || search.isBlank() ? null : search.trim();
        Page<ContentSource> page =
                sourceRepository.findSources(
                        SearchPatterns.lowerContainsPattern(cleanSearch), pageable);
        return PageResponse.from(page, ContentAdminServiceImpl::sourceView);
    }

    @Override
    @Transactional
    public SourceView createSource(AdminSource request, UUID actorId) {
        var source =
                authoringService.createSource(
                        UUID.randomUUID(),
                        request.title(),
                        request.sourceType(),
                        request.sourceUrl(),
                        request.author(),
                        request.licenseCode(),
                        request.licenseUrl(),
                        request.attribution(),
                        request.permissionNote(),
                        actorId);
        return new SourceView(
                source.getId(),
                source.getTitle(),
                source.getSourceType(),
                source.getSourceUrl(),
                source.getAuthor(),
                source.getLicenseCode(),
                source.getStatus(),
                source.getCreatedAt(),
                source.getLicenseUrl(),
                source.getAttribution(),
                source.getPermissionNote(),
                source.isAiProcessingAllowed());
    }

    @Override
    @Transactional
    public SourceView updateSource(UpdateSource request, UUID actorId) {
        var source =
                authoringService.updateSource(
                        request.sourceId(),
                        request.title(),
                        request.sourceType(),
                        request.sourceUrl(),
                        request.author(),
                        request.licenseCode(),
                        request.licenseUrl(),
                        request.attribution(),
                        request.permissionNote(),
                        request.status(),
                        actorId);
        return new SourceView(
                source.getId(),
                source.getTitle(),
                source.getSourceType(),
                source.getSourceUrl(),
                source.getAuthor(),
                source.getLicenseCode(),
                source.getStatus(),
                source.getCreatedAt(),
                source.getLicenseUrl(),
                source.getAttribution(),
                source.getPermissionNote(),
                source.isAiProcessingAllowed());
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AuditEntry> findAuditLogs(
            String search, String entityType, Pageable pageable) {
        String cleanSearch = search == null || search.isBlank() ? null : search.trim();
        String cleanEntity =
                entityType == null || entityType.isBlank() || "ALL".equalsIgnoreCase(entityType)
                        ? null
                        : entityType.trim();

        String searchPattern = SearchPatterns.lowerContainsPattern(cleanSearch);
        Page<AuditLog> page =
                auditLogRepository.findAuditLogs(searchPattern, cleanEntity, pageable);
        var labels = actorLabels(page.getContent());
        return PageResponse.from(page, log -> auditEntry(log, labels));
    }

    @Override
    @Transactional
    public void recordAuditLog(
            UUID actorId,
            String action,
            String entityType,
            UUID entityId,
            String metadata,
            String reason) {
        auditLogRepository.save(
                new AuditLog("USER", actorId, action, entityType, entityId, metadata, reason));
    }

    @Override
    @Transactional(readOnly = true)
    public String findLatestAuditReason(String action, String entityType, UUID entityId) {
        return auditLogRepository
                .findFirstByActionAndEntityTypeAndEntityIdOrderByCreatedAtDesc(
                        action, entityType, entityId)
                .map(AuditLog::getReason)
                .orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public long getStorageReadyBytes() {
        return mediaAssetRepository.sumReadyBytes();
    }

    @Override
    @Transactional(readOnly = true)
    public long getStorageQuotaBytes() {
        long fallback = 10L * 1024 * 1024 * 1024;
        if (storagePoolRepository == null) {
            return fallback;
        }
        return storagePoolRepository
                .findById(MediaReservationServiceImpl.CONTENT_POOL_ID)
                .map(StoragePool::getQuotaBytes)
                .filter(quota -> quota != null && quota > 0)
                .orElse(fallback);
    }

    @Override
    @Transactional(readOnly = true)
    public long getStorageReadyCount() {
        return mediaAssetRepository.countByStatus("READY");
    }

    private static final List<String> CONTENT_AUDIT_ENTITY_TYPES =
            List.of(
                    "WORD",
                    "DECK",
                    "GRAMMAR_TOPIC",
                    "GRAMMAR_LESSON",
                    "QUESTION",
                    "QUESTION_GROUP",
                    "PRACTICE_SET",
                    "CONTENT_REVISION",
                    "CONTENT_SOURCE",
                    "MEDIA_ASSET",
                    "IMPORT_JOB");

    @Override
    @Transactional(readOnly = true)
    public List<AuditEntry> getRecentActivities(int limit) {
        return getRecentActivities(limit, false);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AuditEntry> getRecentActivities(int limit, boolean contentOnly) {
        int size = Math.min(Math.max(limit, 1), 50);
        PageRequest pageable = PageRequest.of(0, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<AuditLog> page =
                contentOnly
                        ? auditLogRepository.findByEntityTypeIn(
                                CONTENT_AUDIT_ENTITY_TYPES, pageable)
                        : auditLogRepository.findAll(pageable);
        var labels = actorLabels(page.getContent());
        return page.getContent().stream().map(log -> auditEntry(log, labels)).toList();
    }

    private RevisionView toRevisionDto(ContentRevisionResponse revision) {
        return new RevisionView(
                revision.getId(),
                revision.getContentItemId(),
                revision.getStatus(),
                revision.getVersionNo(),
                revision.getReviewNote(),
                revision.getPublishedAt(),
                revision.getUpdatedAt(),
                revision.getVersion());
    }

    @Override
    @Transactional(readOnly = true)
    public long countTotalContentItems() {
        return itemRepository.countByArchivedFalse();
    }

    @Override
    @Transactional(readOnly = true)
    public long countPendingReviewRevisions() {
        return revisionRepository.countActiveByStatus("IN_REVIEW");
    }

    @Override
    @Transactional(readOnly = true)
    public ContentEvents.ContentAnalytics getContentAnalytics() {
        List<ContentEvents.ContentCount> typeBreakdown =
                itemRepository.countActiveByContentType().stream()
                        .map(r -> new ContentEvents.ContentCount(r.getKey(), r.getCount()))
                        .toList();

        List<ContentEvents.ContentCount> statusBreakdown =
                itemRepository.countByEffectiveStatus().stream()
                        .map(r -> new ContentEvents.ContentCount(r.getKey(), r.getCount()))
                        .toList();

        long totalActiveItems = 0;
        long publishedItems = 0;
        long inReviewItems = 0;
        long draftItems = 0;
        long archivedItems = 0;
        for (ContentEvents.ContentCount row : statusBreakdown) {
            switch (row.key()) {
                case "PUBLISHED" -> {
                    publishedItems = row.count();
                    totalActiveItems += row.count();
                }
                case "IN_REVIEW" -> {
                    inReviewItems = row.count();
                    totalActiveItems += row.count();
                }
                case "DRAFT" -> {
                    draftItems = row.count();
                    totalActiveItems += row.count();
                }
                case "ARCHIVED" -> archivedItems = row.count();
                default -> totalActiveItems += row.count();
            }
        }

        return new ContentEvents.ContentAnalytics(
                totalActiveItems,
                publishedItems,
                inReviewItems,
                draftItems,
                archivedItems,
                typeBreakdown,
                statusBreakdown);
    }

    private static SourceView sourceView(ContentSource source) {
        return new SourceView(
                source.getId(),
                source.getTitle(),
                source.getSourceType(),
                source.getSourceUrl(),
                source.getAuthor(),
                source.getLicenseCode(),
                source.getStatus(),
                source.getCreatedAt(),
                source.getLicenseUrl(),
                source.getAttribution(),
                source.getPermissionNote(),
                source.isAiProcessingAllowed());
    }

    private Map<UUID, IdentityEvents.UserLabel> userLabels(Set<UUID> userIds) {
        Set<UUID> known = new HashSet<>(userIds);
        known.remove(null);
        return known.isEmpty() ? Map.of() : identityEvents.findUserLabels(known);
    }

    private Map<UUID, IdentityEvents.UserLabel> actorLabels(List<AuditLog> logs) {
        Set<UUID> ids = new HashSet<>();
        logs.forEach(log -> ids.add(log.getActorUserId()));
        return userLabels(ids);
    }

    private static String displayName(Map<UUID, IdentityEvents.UserLabel> labels, UUID userId) {
        var label = userId == null ? null : labels.get(userId);
        return label != null ? label.displayName() : "Không xác định";
    }

    private static AuditEntry auditEntry(AuditLog log, Map<UUID, IdentityEvents.UserLabel> labels) {
        UUID actorId = log.getActorUserId();
        var actor = actorId == null ? null : labels.get(actorId);
        String severity = "INFO";
        if (log.getAction().contains("LOCK")
                || log.getAction().contains("DELETE")
                || log.getAction().contains("REVOKE")
                || log.getAction().contains("REJECT")) {
            severity = "WARNING";
        }
        return new AuditEntry(
                log.getId(),
                actor != null ? actor.email() : actorId != null ? actorId.toString() : "SYSTEM",
                actorId == null ? "Hệ thống" : displayName(labels, actorId),
                log.getAction(),
                log.getEntityType(),
                log.getEntityId(),
                log.getReason() != null ? log.getReason() : log.getAction(),
                log.getIpAddress(),
                log.getCreatedAt(),
                severity);
    }

    @Override
    public ContentEvents.UploadRequestView reserveMediaUpload(
            UUID actorId, ContentEvents.ReserveUploadRequest request) {
        com.masterenglish.api.modules.content.dto.response.ReserveMediaUploadResult res =
                mediaReservationService.reserveContentUpload(
                        actorId,
                        new com.masterenglish.api.modules.content.dto.request
                                .ReserveMediaUploadRequest(
                                request.fileName(),
                                request.mimeType(),
                                request.declaredSizeBytes(),
                                request.sourceId()));
        String uploadUrl =
                "/api/v1/admin/media/upload-requests/" + res.uploadRequestId() + "/bytes";
        return new ContentEvents.UploadRequestView(
                res.uploadRequestId(),
                res.mediaId(),
                uploadUrl,
                res.expiresAt(),
                res.status(),
                res.maxSizeBytes());
    }

    @Override
    public ContentEvents.StageResult stageMediaUpload(
            UUID actorId,
            UUID uploadRequestId,
            java.io.InputStream inputStream,
            String contentType) {
        var res =
                mediaStagingService.stageMediaUpload(
                        actorId, uploadRequestId, inputStream, contentType);
        return new ContentEvents.StageResult(
                res.uploadRequestId(),
                res.mediaId(),
                res.sizeBytes(),
                res.sha256Checksum(),
                res.status());
    }

    @Override
    public ContentEvents.CompleteResult completeMediaUpload(
            UUID actorId, UUID uploadRequestId, boolean sync) {
        if (sync) {
            var res = mediaVerificationService.completeAndVerify(actorId, uploadRequestId);
            return new ContentEvents.CompleteResult(
                    res.uploadRequestId(),
                    res.mediaId(),
                    res.status(),
                    res.verificationDeadlineAt(),
                    res.claimToken(),
                    res.leaseUntil(),
                    res.leaseAcquired(),
                    res.stagedSizeBytes(),
                    res.stagedSha256());
        } else {
            var claimed = mediaVerificationService.completeUpload(actorId, uploadRequestId);
            if (claimed.leaseAcquired() && claimed.claimToken() != null) {
                UUID finalClaimToken = claimed.claimToken();
                Runnable verifyTask =
                        () -> {
                            try {
                                mediaVerificationService.verifyAndFinalize(
                                        uploadRequestId, finalClaimToken);
                            } catch (Exception e) {
                                log.warn(
                                        "Async media verification failed for uploadRequestId={}",
                                        uploadRequestId,
                                        e);
                            }
                        };
                if (asyncExecutor != null) {
                    asyncExecutor.execute(verifyTask);
                } else {
                    Thread.ofVirtual().name("media-verify-" + uploadRequestId).start(verifyTask);
                }
            }
            return new ContentEvents.CompleteResult(
                    claimed.uploadRequestId(),
                    claimed.mediaId(),
                    claimed.status(),
                    claimed.verificationDeadlineAt(),
                    claimed.claimToken(),
                    claimed.leaseUntil(),
                    claimed.leaseAcquired(),
                    claimed.stagedSizeBytes(),
                    claimed.stagedSha256());
        }
    }

    @Override
    @Transactional
    public ContentEvents.UploadStatusView getMediaUploadStatus(UUID actorId, UUID uploadRequestId) {
        identityEvents.verifyContentAdmin(actorId);
        com.masterenglish.api.modules.content.entity.MediaUploadGrant grant =
                uploadGrantRepository
                        .findById(uploadRequestId)
                        .orElseThrow(
                                () ->
                                        new com.masterenglish.api.common.error.BusinessException(
                                                com.masterenglish.api.common.error.ErrorCode
                                                        .RESOURCE_NOT_FOUND,
                                                "Upload request not found."));
        com.masterenglish.api.modules.content.entity.MediaAsset asset =
                mediaAssetRepository
                        .findById(grant.getMediaId())
                        .orElseThrow(
                                () ->
                                        new com.masterenglish.api.common.error.BusinessException(
                                                com.masterenglish.api.common.error.ErrorCode
                                                        .RESOURCE_NOT_FOUND,
                                                "Media asset not found."));
        if (!Objects.equals(asset.getUploadedBy(), actorId)) {
            throw new com.masterenglish.api.common.error.BusinessException(
                    com.masterenglish.api.common.error.ErrorCode.RESOURCE_NOT_FOUND,
                    "Upload request not found.");
        }
        return new ContentEvents.UploadStatusView(
                grant.getId(),
                grant.getMediaId(),
                grant.getStatus(),
                grant.getExpiresAt(),
                grant.getDeclaredSizeBytes(),
                grant.getDeclaredMimeType(),
                grant.getStagedSizeBytes(),
                grant.getStagedSha256(),
                grant.getStagedAt(),
                grant.getFinishedAt(),
                grant.getFailureCode());
    }

    @Override
    @Transactional
    public PageResponse<ContentEvents.MediaAssetView> findMediaAssets(
            UUID actorId, String mediaType, String search, Pageable pageable) {
        identityEvents.verifyContentAdmin(actorId);
        if (mediaType != null && !mediaType.equals("IMAGE") && !mediaType.equals("AUDIO")) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "mediaType phải là IMAGE hoặc AUDIO.");
        }
        String pattern =
                com.masterenglish.api.common.api.SearchPatterns.lowerContainsPattern(search);
        return PageResponse.from(
                mediaAssetRepository.findVisible(
                        actorId,
                        mediaType == null ? "" : mediaType,
                        pattern == null ? "%" : pattern,
                        pageable),
                this::toMediaAssetView);
    }

    @Override
    @Transactional
    public ContentEvents.MediaAssetView getMediaAsset(UUID actorId, UUID assetId) {
        identityEvents.verifyContentAdmin(actorId);
        com.masterenglish.api.modules.content.entity.MediaAsset asset =
                mediaAssetRepository
                        .findById(assetId)
                        .orElseThrow(
                                () ->
                                        new com.masterenglish.api.common.error.BusinessException(
                                                com.masterenglish.api.common.error.ErrorCode
                                                        .RESOURCE_NOT_FOUND,
                                                "Media asset not found."));
        // Học liệu READY dùng chung giữa các content admin; còn lại chỉ chủ tệp
        boolean shared = "CONTENT".equals(asset.getPurpose()) && "READY".equals(asset.getStatus());
        if (!shared && !Objects.equals(asset.getUploadedBy(), actorId)) {
            throw new com.masterenglish.api.common.error.BusinessException(
                    com.masterenglish.api.common.error.ErrorCode.RESOURCE_NOT_FOUND,
                    "Media asset not found.");
        }
        return toMediaAssetView(asset);
    }

    @Override
    @Transactional
    public ContentEvents.MediaAssetView archiveMediaAsset(UUID actorId, UUID assetId) {
        identityEvents.verifyContentAdmin(actorId);
        com.masterenglish.api.modules.content.entity.MediaAsset asset =
                mediaAssetRepository
                        .findByIdForUpdate(assetId)
                        .orElseThrow(
                                () ->
                                        new com.masterenglish.api.common.error.BusinessException(
                                                com.masterenglish.api.common.error.ErrorCode
                                                        .RESOURCE_NOT_FOUND,
                                                "Media asset not found."));
        if (!Objects.equals(asset.getUploadedBy(), actorId)) {
            throw new com.masterenglish.api.common.error.BusinessException(
                    com.masterenglish.api.common.error.ErrorCode.RESOURCE_NOT_FOUND,
                    "Media asset not found.");
        }
        if (!"READY".equals(asset.getStatus())) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "Only READY media assets can be archived.");
        }
        if (revisionMediaRefRepository.existsPublishedReference(assetId)) {
            throw new BusinessException(
                    ErrorCode.CONFLICT, "Media asset is still referenced by published content.");
        }
        asset.archive();
        mediaAssetRepository.saveAndFlush(asset);
        return toMediaAssetView(asset);
    }

    private ContentEvents.MediaAssetView toMediaAssetView(
            com.masterenglish.api.modules.content.entity.MediaAsset asset) {
        return new ContentEvents.MediaAssetView(
                asset.getId(),
                asset.getMediaType(),
                asset.getPurpose(),
                asset.getOriginalFilename(),
                asset.getMimeType(),
                asset.getFileSizeBytes(),
                asset.getDurationMs(),
                asset.getWidth(),
                asset.getHeight(),
                asset.getChecksumSha256(),
                asset.getSourceId(),
                asset.getUploadedBy(),
                asset.getStatus(),
                asset.getFailureCode(),
                asset.getArchivedAt(),
                asset.getCreatedAt(),
                asset.getUpdatedAt());
    }

    @Override
    public void setAiProcessingPermission(UUID id, boolean allowed, String reason, UUID actorId) {
        authoringService.setAiProcessingPermission(id, allowed, reason, actorId);
    }
}
