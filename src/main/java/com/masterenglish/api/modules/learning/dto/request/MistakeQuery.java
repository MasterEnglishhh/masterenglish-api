package com.masterenglish.api.modules.learning.dto.request;

import java.util.UUID;

public record MistakeQuery(
        String status,
        String category,
        Integer partNumber,
        UUID topicId,
        Integer page,
        Integer size) {}
