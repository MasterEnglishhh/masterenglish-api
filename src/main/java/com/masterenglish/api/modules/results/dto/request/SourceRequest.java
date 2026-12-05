package com.masterenglish.api.modules.results.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record SourceRequest(
        @NotNull String type,
        UUID practiceSetId,
        UUID topicId,
        List<UUID> topicIds,
        List<UUID> mistakeIds,
        List<Integer> partNumbers) {
    public SourceRequest(String type, UUID practiceSetId, UUID topicId, List<UUID> topicIds) {
        this(type, practiceSetId, topicId, topicIds, null, null);
    }

    public SourceRequest(
            String type,
            UUID practiceSetId,
            UUID topicId,
            List<UUID> topicIds,
            List<UUID> mistakeIds) {
        this(type, practiceSetId, topicId, topicIds, mistakeIds, null);
    }
}
