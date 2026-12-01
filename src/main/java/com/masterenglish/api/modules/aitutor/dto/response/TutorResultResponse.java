package com.masterenglish.api.modules.aitutor.dto.response;

import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import java.util.*;

public record TutorResultResponse(
        UUID id,
        String status,
        Object answer,
        String errorCode,
        List<Resource> relatedLessons,
        List<Resource> relatedDecks) {}
