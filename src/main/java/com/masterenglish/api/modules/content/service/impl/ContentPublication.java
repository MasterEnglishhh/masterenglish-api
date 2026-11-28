package com.masterenglish.api.modules.content.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.DeckFirstPublished;
import com.masterenglish.api.common.events.ContentEvents.RevisionPublished;
import com.masterenglish.api.modules.content.entity.ContentItem;
import com.masterenglish.api.modules.content.entity.ContentRevision;
import com.masterenglish.api.modules.content.entity.ContentSource;
import com.masterenglish.api.modules.content.entity.RevisionDependency;
import com.masterenglish.api.modules.content.entity.RevisionMediaRef;
import com.masterenglish.api.modules.content.repository.ContentSourceLinkRepository;
import com.masterenglish.api.modules.content.repository.ContentSourceRepository;
import com.masterenglish.api.modules.content.repository.RevisionDependencyRepository;
import com.masterenglish.api.modules.content.repository.RevisionMediaRefRepository;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class ContentPublication {
    // Types with a snapshot validator registered in another module. Add a type here when its module
    // starts validating, so publication of unvalidated types fails with 400 instead of 500.
    private static final Set<String> VALIDATED_TYPES =
            Set.of(
                    "WORD",
                    "DECK",
                    "GRAMMAR_TOPIC",
                    "GRAMMAR_LESSON",
                    "QUESTION",
                    "QUESTION_GROUP",
                    "PRACTICE_SET");

    private final ContentSnapshots snapshots;
    private final ContentSourceLinkRepository sourceLinks;
    private final ContentSourceRepository sources;
    private final RevisionDependencyRepository dependencies;
    private final RevisionMediaRefRepository mediaRefs;
    private final ContentEvents contentEvents;
    private final ObjectMapper mapper;

    ContentPublication(
            ContentSnapshots snapshots,
            ContentSourceLinkRepository sourceLinks,
            ContentSourceRepository sources,
            RevisionDependencyRepository dependencies,
            RevisionMediaRefRepository mediaRefs,
            ContentEvents contentEvents,
            ObjectMapper mapper) {
        this.snapshots = snapshots;
        this.sourceLinks = sourceLinks;
        this.sources = sources;
        this.dependencies = dependencies;
        this.mediaRefs = mediaRefs;
        this.contentEvents = contentEvents;
        this.mapper = mapper;
    }

    /** Runs inside the authoring transaction before the revision becomes immutable. */
    void prepare(ContentItem item, ContentRevision revision) {
        String type = item.getContentType();
        if (!VALIDATED_TYPES.contains(type)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Unsupported content type: " + type);
        }
        JsonNode data = snapshots.data(revision.getSnapshot());
        contentEvents.validateSnapshot(item.getId(), type, data);
        captureSources(revision.getId());
        if ("DECK".equals(type)) {
            recordDeckDependencies(revision.getId(), data.path("members"));
        }
        if ("GRAMMAR_LESSON".equals(type)) {
            recordLessonDependency(revision.getId(), data);
        }
        if ("QUESTION".equals(type) || "QUESTION_GROUP".equals(type)) {
            recordMediaRefs(revision.getId(), data.path("materials"));
        }
    }

    private void recordMediaRefs(UUID revisionId, JsonNode materials) {
        if (!materials.isArray()) {
            return;
        }
        Set<RevisionMediaRef.RevisionMediaRefId> seen = new LinkedHashSet<>();
        for (JsonNode material : materials) {
            JsonNode mediaNode = material.path("media_asset_id");
            if (!mediaNode.isTextual() || mediaNode.asText().isBlank()) {
                continue;
            }
            UUID mediaId = UUID.fromString(mediaNode.asText());
            String materialType = material.path("material_type").asText("");
            String visibility = material.path("visibility").asText("");
            String usageRole =
                    "TRANSCRIPT".equals(materialType)
                            ? "TRANSCRIPT"
                            : ("AFTER_SUBMIT".equals(visibility) ? "EXPLANATION" : "STIMULUS");
            var refId = new RevisionMediaRef.RevisionMediaRefId(revisionId, mediaId, usageRole);
            if (seen.add(refId)) {
                mediaRefs.save(new RevisionMediaRef(revisionId, mediaId, usageRole));
            }
        }
    }

    void revisionPublished(
            ContentItem item, ContentRevision revision, boolean firstManualPublication) {
        contentEvents.revisionPublished(
                new RevisionPublished(
                        item.getId(),
                        revision.getId(),
                        item.getContentType(),
                        revision.getSnapshot()));
        if (firstManualPublication
                && "DECK".equals(item.getContentType())
                && item.allowsRevisionChanges()
                && isManualNamespace(item.getImportNamespace())) {
            JsonNode data = snapshots.data(revision.getSnapshot());
            String title = data.path("title").asText("");
            String level = data.hasNonNull("level") ? data.path("level").asText(null) : null;
            contentEvents.deckFirstPublished(
                    new DeckFirstPublished(item.getId(), revision.getId(), title, level));
        }
    }

    private static boolean isManualNamespace(String importNamespace) {
        return importNamespace == null || "admin".equals(importNamespace);
    }

    private void recordDeckDependencies(UUID revisionId, JsonNode members) {
        for (JsonNode member : members) {
            UUID pinnedRevision = UUID.fromString(member.path("pinned_word_revision_id").asText());
            String relationKey = "deck_member:" + member.path("word_sense_id").asText();
            dependencies.save(new RevisionDependency(revisionId, relationKey, pinnedRevision));
        }
    }

    /** A lesson pins the topic revision it was validated against, so the pin stays on record. */
    private void recordLessonDependency(UUID revisionId, JsonNode data) {
        UUID topicId = UUID.fromString(data.path("topic_id").asText());
        UUID pinnedRevision = UUID.fromString(data.path("pinned_topic_revision_id").asText());
        dependencies.save(new RevisionDependency(revisionId, "topic:" + topicId, pinnedRevision));
    }

    private void captureSources(UUID revisionId) {
        var links = sourceLinks.findByIdRevisionId(revisionId);
        if (links.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Published content needs a declared source.");
        }
        for (var link : links) {
            ContentSource source =
                    sources.findByIdForShare(link.getId().getSourceId())
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    ErrorCode.VALIDATION_ERROR,
                                                    "Source unavailable."));
            if (!source.availableForPublication()) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR,
                        "Active source and declared permission required.");
            }
            link.captureSourceSnapshot(mapper.valueToTree(source).toString());
        }
    }
}
