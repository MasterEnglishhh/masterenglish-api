package com.masterenglish.api.modules.content.service;

import com.masterenglish.api.common.events.ContentEvents.SenseAudioTarget;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public interface PronunciationService {
    String audioUrl(UUID wordId, UUID revisionId);

    Map<UUID, String> audioUrls(Map<UUID, UUID> wordRevisions);

    String audioUrl(UUID wordId, UUID revisionId, UUID senseId);

    Map<UUID, String> senseAudioUrls(List<SenseAudioTarget> targets);

    URI playbackLocation(UUID revisionId);

    URI playbackLocation(UUID revisionId, UUID senseId);
}
