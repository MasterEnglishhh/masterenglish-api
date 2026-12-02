package com.masterenglish.api.modules.practice.dto.response;

public record PracticeSetAvailabilityResponse(Status status, int maxQuestionCount) {
    public enum Status {
        READY,
        NOT_SELECTABLE,
        DECK_NOT_STUDIED,
        NO_ELIGIBLE_QUESTIONS
    }
}
