package com.masterenglish.api.modules.content.service;

import com.masterenglish.api.common.events.ContentEvents;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ContentQueryService {
    boolean isItemActive(UUID itemId);

    Optional<String> snapshot(UUID itemId, UUID revisionId, String type, boolean lock);

    boolean isTutorProcessingAllowed(List<UUID> revisionIds, boolean lock);

    Map<UUID, String> snapshots(Map<UUID, UUID> itemRevisions, String type);

    Map<UUID, ContentEvents.MediaDescriptor> describeMedia(Set<UUID> ids);

    Optional<URI> mediaPlaybackLocation(UUID mediaId);

    boolean lockPublishedForNotification(UUID itemId, String type);
}
