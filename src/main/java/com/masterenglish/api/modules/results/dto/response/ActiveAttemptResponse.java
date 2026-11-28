package com.masterenglish.api.modules.results.dto.response;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Active/read-only attempt response; never carries answer keys, explanations, or transcripts. */
public record ActiveAttemptResponse(
        UUID id,
        String category,
        String attemptMode,
        String status,
        SourceResponse source,
        int totalCount,
        Instant startedAt,
        Instant lastActiveAt,
        Instant deadlineAt,
        List<GroupResponse> groups,
        List<QuestionResponse> questions,
        Map<UUID, SavedAnswerResponse> savedAnswers) {

    public record SourceResponse(String type, UUID practiceSetId, List<UUID> topicIds) {}

    public record GroupResponse(
            UUID groupSnapshotId,
            int ordinal,
            int partNumber,
            String groupType,
            String title,
            Integer speakerCount,
            List<MaterialResponse> materials) {}

    public record MaterialResponse(
            String materialKey,
            String materialType,
            int position,
            String mediaUrl,
            // Plain map: the web layer uses Jackson 3 and cannot serialize a Jackson 2 tree.
            Map<String, Object> body) {}

    public record QuestionResponse(
            UUID snapshotId,
            int ordinal,
            int displayNumber,
            UUID groupSnapshotId,
            Integer partNumber,
            String questionKind,
            String optionDisplay,
            String prompt,
            String blankKey,
            String insertSentence,
            List<RefResponse> refs,
            List<MaterialResponse> materials,
            List<OptionResponse> options) {}

    public record OptionResponse(UUID optionId, String label, String body) {}

    public record SavedAnswerResponse(UUID selectedOptionId, int version) {}
}
