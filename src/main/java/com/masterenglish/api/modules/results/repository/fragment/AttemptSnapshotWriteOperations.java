package com.masterenglish.api.modules.results.repository.fragment;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Bulk native snapshot writes executed inside the start transaction (brief T3 §3.M5). */
public interface AttemptSnapshotWriteOperations {

    void insertAttempt(NewAttemptRow attempt);

    void insertSourceTopics(UUID attemptId, List<UUID> topicIds);

    void insertGroupSnapshots(UUID attemptId, List<GroupSnapshotRow> rows);

    void insertQuestionSnapshotsAndEmptyAnswerSlots(
            UUID attemptId, List<QuestionSnapshotRow> rows, Instant now);

    void insertOptions(UUID attemptId, List<OptionRow> rows);

    void insertMediaRefs(UUID attemptId, Set<UUID> mediaAssetIds);

    record NewAttemptRow(
            UUID id,
            UUID userId,
            String category,
            String sourceType,
            UUID sourceTopicId,
            UUID sourceSetId,
            UUID sourceRevisionId,
            String sourceConfigJson,
            UUID requestId,
            String requestHash,
            int totalCount,
            String attemptMode,
            Instant now,
            Instant deadlineAt,
            Integer timeLimitSeconds) {
        public NewAttemptRow(
                UUID id,
                UUID userId,
                String category,
                String sourceType,
                UUID sourceTopicId,
                UUID sourceSetId,
                UUID sourceRevisionId,
                String sourceConfigJson,
                UUID requestId,
                String requestHash,
                int totalCount,
                String attemptMode,
                Instant now) {
            this(
                    id,
                    userId,
                    category,
                    sourceType,
                    sourceTopicId,
                    sourceSetId,
                    sourceRevisionId,
                    sourceConfigJson,
                    requestId,
                    requestHash,
                    totalCount,
                    attemptMode,
                    now,
                    null,
                    null);
        }
    }

    record GroupSnapshotRow(
            UUID id,
            UUID sourceGroupId,
            UUID sourceRevisionId,
            int ordinal,
            int partNumber,
            int expectedQuestionCount,
            String publicJson,
            String privateJson) {}

    record QuestionSnapshotRow(
            int position,
            UUID id,
            UUID questionId,
            UUID topicId,
            String practiceMode,
            UUID groupSnapshotId,
            UUID sourceRevisionId,
            String category,
            Integer partNumber,
            String optionOrder,
            String questionJson,
            String keyJson) {}

    record OptionRow(
            UUID id,
            int questionPosition,
            int position,
            String body,
            UUID snapshotId,
            UUID sourceOptionId) {}
}
