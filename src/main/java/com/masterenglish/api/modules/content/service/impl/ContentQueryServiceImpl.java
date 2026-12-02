package com.masterenglish.api.modules.content.service.impl;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.modules.content.entity.MediaAsset;
import com.masterenglish.api.modules.content.repository.ContentItemRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.MediaAssetRepository;
import com.masterenglish.api.modules.content.service.ContentQueryService;
import java.net.URI;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class ContentQueryServiceImpl implements ContentQueryService {

    private final ContentItemRepository itemRepository;
    private final ContentRevisionRepository revisionRepository;
    private final MediaAssetRepository mediaAssetRepository;
    private final ObjectProvider<PronunciationStorage> storage;

    public ContentQueryServiceImpl(
            ContentItemRepository itemRepository,
            ContentRevisionRepository revisionRepository,
            MediaAssetRepository mediaAssetRepository,
            ObjectProvider<PronunciationStorage> storage) {
        this.itemRepository = itemRepository;
        this.revisionRepository = revisionRepository;
        this.mediaAssetRepository = mediaAssetRepository;
        this.storage = storage;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isItemActive(UUID itemId) {
        return itemRepository
                .findById(itemId)
                .map(item -> !item.isArchived() && item.getAccessRevokedAt() == null)
                .orElse(false);
    }

    @Override
    @Transactional
    public Optional<String> snapshot(UUID itemId, UUID revisionId, String type, boolean lock) {
        log.debug("Reading content snapshot {} with locking={}", revisionId, lock);
        return revisionRepository.snapshot(itemId, revisionId, type, lock);
    }

    @Override
    @Transactional
    public boolean isTutorProcessingAllowed(List<UUID> revisionIds, boolean lock) {
        if (revisionIds == null || revisionIds.isEmpty()) {
            return false;
        }
        UUID[] uniqueIds =
                revisionIds.stream()
                        .filter(java.util.Objects::nonNull)
                        .distinct()
                        .toArray(UUID[]::new);
        if (uniqueIds.length != revisionIds.size()) {
            return false;
        }
        if (lock) {
            revisionRepository.lockTutorItems(uniqueIds);
            revisionRepository.lockTutorMedia(uniqueIds);
            revisionRepository.lockTutorSources(uniqueIds);
        }
        return revisionRepository.areAllTutorProcessingAllowed(uniqueIds);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> snapshots(Map<UUID, UUID> revisionItems, String type) {
        if (revisionItems == null || revisionItems.isEmpty()) {
            return Map.of();
        }
        Set<UUID> revisionIds = new HashSet<>();
        for (UUID revId : revisionItems.keySet()) {
            if (revId != null) {
                revisionIds.add(revId);
            }
        }
        if (revisionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> result = new LinkedHashMap<>();
        for (var row : revisionRepository.findPublishedSnapshots(revisionIds, type)) {
            UUID expectedItemId = revisionItems.get(row.getRevisionId());
            if (expectedItemId != null && expectedItemId.equals(row.getItemId())) {
                result.put(row.getRevisionId(), row.getSnapshot());
            }
        }
        return Collections.unmodifiableMap(result);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, ContentEvents.MediaDescriptor> describeMedia(Set<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, ContentEvents.MediaDescriptor> out = new LinkedHashMap<>();
        for (MediaAsset asset : mediaAssetRepository.findAllById(ids)) {
            if (!"CONTENT".equals(asset.getPurpose())) {
                continue;
            }
            out.put(
                    asset.getId(),
                    new ContentEvents.MediaDescriptor(
                            asset.getId(),
                            asset.getMediaType(),
                            asset.getMimeType(),
                            asset.getFileSizeBytes() != null ? asset.getFileSizeBytes() : 0L,
                            asset.getDurationMs(),
                            asset.getStatus()));
        }
        return Collections.unmodifiableMap(out);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<URI> mediaPlaybackLocation(UUID mediaId) {
        PronunciationStorage backend = storage.getIfAvailable();
        if (backend == null || mediaId == null) {
            return Optional.empty();
        }
        return mediaAssetRepository
                .findById(mediaId)
                .filter(asset -> "CONTENT".equals(asset.getPurpose()))
                .filter(
                        asset ->
                                "READY".equals(asset.getStatus())
                                        || "ARCHIVED".equals(asset.getStatus()))
                .filter(
                        asset ->
                                backend.bucket().equals(asset.getBucket())
                                        && asset.getObjectKey() != null)
                .filter(asset -> !mediaAssetRepository.isMediaAccessRevoked(asset.getId()))
                .map(asset -> backend.signGet(asset.getObjectKey()));
    }

    @Override
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public boolean lockPublishedForNotification(UUID itemId, String type) {
        return revisionRepository.findPublishedRevisionForShare(itemId, type).isPresent();
    }
}
