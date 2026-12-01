package com.masterenglish.api.modules.aitutor.dto.response;

public record TutorStatusResponse(
        boolean enabled, long remainingRequests, long dailyRequestLimit) {}
