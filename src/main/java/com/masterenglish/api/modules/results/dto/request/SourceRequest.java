package com.masterenglish.api.modules.results.dto.request;

import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;

public record SourceRequest(
        @NotNull String type, UUID practiceSetId, UUID topicId, List<UUID> topicIds) {}
