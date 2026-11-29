package com.masterenglish.api.modules.content.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents.SenseAudioTarget;
import com.masterenglish.api.common.storage.PronunciationStorage;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository.RevisionAsset;
import com.masterenglish.api.modules.content.repository.ContentRevisionRepository.SenseAsset;
import com.masterenglish.api.modules.content.service.PronunciationService;
import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class PronunciationServiceImpl implements PronunciationService {
    private final ContentRevisionRepository repository;
    private final ObjectProvider<PronunciationStorage> storage;

    public PronunciationServiceImpl(
            ContentRevisionRepository repository, ObjectProvider<PronunciationStorage> storage) {
        this.repository = repository;
        this.storage = storage;
    }

    @Override
    @Transactional(readOnly = true)
    public String audioUrl(UUID wordId, UUID revisionId) {
        var backend = storage.getIfAvailable();
        if (backend == null) return null;
        return repository
                .findPlayableAsset(revisionId)
                .filter(a -> a.getWordId().equals(wordId) && a.getBucket().equals(backend.bucket()))
                .map(a -> "/api/v1/vocabulary/pronunciations/" + revisionId)
                .orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public String audioUrl(UUID wordId, UUID revisionId, UUID senseId) {
        if (senseId == null) {
            return audioUrl(wordId, revisionId);
        }
        var backend = storage.getIfAvailable();
        if (backend == null) return null;
        String senseIdStr = senseId.toString();
        if (!repository.hasSenseInRevision(revisionId, senseIdStr)) {
            return null;
        }
        var senseAsset =
                repository
                        .findPlayableSenseAsset(revisionId, senseIdStr)
                        .filter(
                                a ->
                                        a.getWordId().equals(wordId)
                                                && a.getBucket().equals(backend.bucket()));
        if (senseAsset.isPresent()) {
            return "/api/v1/vocabulary/pronunciations/" + revisionId + "?senseId=" + senseId;
        }
        // Legacy fallback only within the same revision (Word-level audio)
        return audioUrl(wordId, revisionId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> audioUrls(Map<UUID, UUID> wordRevisions) {
        var backend = storage.getIfAvailable();
        if (backend == null || wordRevisions == null || wordRevisions.isEmpty()) {
            return Map.of();
        }
        Set<UUID> revisionIds = new HashSet<>();
        for (UUID revId : wordRevisions.values()) {
            if (revId != null) {
                revisionIds.add(revId);
            }
        }
        if (revisionIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, RevisionAsset> assetsByRevision = new HashMap<>();
        for (RevisionAsset asset : repository.findPlayableAssets(revisionIds)) {
            if (backend.bucket().equals(asset.getBucket())) {
                assetsByRevision.put(asset.getRevisionId(), asset);
            }
        }
        Map<UUID, String> urls = new LinkedHashMap<>();
        wordRevisions.forEach(
                (wordId, revId) -> {
                    if (wordId == null || revId == null) {
                        return;
                    }
                    RevisionAsset asset = assetsByRevision.get(revId);
                    if (asset != null && wordId.equals(asset.getWordId())) {
                        urls.put(wordId, "/api/v1/vocabulary/pronunciations/" + revId);
                    }
                });
        return urls;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, String> senseAudioUrls(List<SenseAudioTarget> targets) {
        var backend = storage.getIfAvailable();
        if (backend == null || targets == null || targets.isEmpty()) {
            return Map.of();
        }
        Set<UUID> revisionIds = new HashSet<>();
        Set<String> senseIdStrings = new HashSet<>();
        for (SenseAudioTarget target : targets) {
            if (target.wordId() != null
                    && target.revisionId() != null
                    && target.senseId() != null) {
                revisionIds.add(target.revisionId());
                senseIdStrings.add(target.senseId().toString());
            }
        }
        if (revisionIds.isEmpty() || senseIdStrings.isEmpty()) {
            return Map.of();
        }
        Map<UUID, RevisionAsset> wordAssets = new HashMap<>();
        for (RevisionAsset asset : repository.findPlayableAssets(revisionIds)) {
            if (backend.bucket().equals(asset.getBucket())) {
                wordAssets.put(asset.getRevisionId(), asset);
            }
        }
        Map<String, SenseAsset> senseAssets = new HashMap<>();
        for (SenseAsset asset : repository.findRevisionSenseAssets(revisionIds, senseIdStrings)) {
            senseAssets.put(asset.getRevisionId() + ":" + asset.getSenseId(), asset);
        }
        Map<UUID, String> urls = new LinkedHashMap<>();
        for (SenseAudioTarget target : targets) {
            if (target.wordId() == null
                    || target.revisionId() == null
                    || target.senseId() == null) {
                continue;
            }
            SenseAsset entry = senseAssets.get(target.revisionId() + ":" + target.senseId());
            if (entry == null) {
                continue;
            }
            if (entry.getKey() != null
                    && target.wordId().equals(entry.getWordId())
                    && backend.bucket().equals(entry.getBucket())) {
                urls.put(
                        target.senseId(),
                        "/api/v1/vocabulary/pronunciations/"
                                + target.revisionId()
                                + "?senseId="
                                + target.senseId());
            } else {
                RevisionAsset fallback = wordAssets.get(target.revisionId());
                if (fallback != null && target.wordId().equals(fallback.getWordId())) {
                    urls.put(
                            target.senseId(),
                            "/api/v1/vocabulary/pronunciations/" + target.revisionId());
                }
            }
        }
        return urls;
    }

    @Override
    @Transactional(readOnly = true)
    public URI playbackLocation(UUID revisionId) {
        log.debug("Resolving pronunciation playback for revision {}", revisionId);
        var backend = storage.getIfAvailable();
        if (backend == null) throw unavailable();
        var found =
                repository
                        .findPlayableAsset(revisionId)
                        .filter(a -> a.getBucket().equals(backend.bucket()))
                        .filter(a -> repository.isPlaybackAllowed(a.getWordId(), revisionId))
                        .orElseThrow(PronunciationServiceImpl::unavailable);
        return backend.signGet(found.getKey());
    }

    @Override
    @Transactional(readOnly = true)
    public URI playbackLocation(UUID revisionId, UUID senseId) {
        if (senseId == null) {
            return playbackLocation(revisionId);
        }
        log.debug(
                "Resolving sense pronunciation playback for revision {} sense {}",
                revisionId,
                senseId);
        var backend = storage.getIfAvailable();
        if (backend == null) throw unavailable();
        String senseIdStr = senseId.toString();
        if (!repository.hasSenseInRevision(revisionId, senseIdStr)) {
            throw unavailable();
        }
        var found =
                repository
                        .findPlayableSenseAsset(revisionId, senseIdStr)
                        .or(() -> repository.findPlayableAsset(revisionId))
                        .filter(a -> a.getBucket().equals(backend.bucket()))
                        .filter(a -> repository.isPlaybackAllowed(a.getWordId(), revisionId))
                        .orElseThrow(PronunciationServiceImpl::unavailable);
        return backend.signGet(found.getKey());
    }

    private static BusinessException unavailable() {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Pronunciation unavailable.");
    }
}
