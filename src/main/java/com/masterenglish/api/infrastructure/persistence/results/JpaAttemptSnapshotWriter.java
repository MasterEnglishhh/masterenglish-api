package com.masterenglish.api.infrastructure.persistence.results;

import com.masterenglish.api.modules.results.repository.fragment.AttemptSnapshotWriteOperations;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

class JpaAttemptSnapshotWriter implements AttemptSnapshotWriteOperations {

    private final EntityManager entityManager;

    JpaAttemptSnapshotWriter(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    public void insertAttempt(NewAttemptRow attempt) {
        entityManager
                .createNativeQuery(
                        """
                        INSERT INTO attempts (id, user_id, category, source_type, source_topic_id,
                            source_set_id, source_revision_id, source_config, request_id, request_hash,
                            status, total_count, attempt_mode, scoring_version, snapshot_sealed_at,
                            started_at, last_active_at, deadline_at, time_limit_seconds, version, updated_at)
                        VALUES (:id, :userId, :category, :sourceType, CAST(:sourceTopicId AS uuid),
                            CAST(:sourceSetId AS uuid), CAST(:sourceRevisionId AS uuid),
                            CAST(:sourceConfig AS jsonb), :requestId, :requestHash,
                            'IN_PROGRESS', :totalCount, :attemptMode, 2, :now,
                            :now, :now, CAST(:deadlineAt AS timestamptz), CAST(:timeLimitSeconds AS integer), 0, :now)
                        """)
                .setParameter("id", attempt.id())
                .setParameter("userId", attempt.userId())
                .setParameter("category", attempt.category())
                .setParameter("sourceType", attempt.sourceType())
                .setParameter("sourceTopicId", attempt.sourceTopicId())
                .setParameter("sourceSetId", attempt.sourceSetId())
                .setParameter("sourceRevisionId", attempt.sourceRevisionId())
                .setParameter("sourceConfig", attempt.sourceConfigJson())
                .setParameter("requestId", attempt.requestId())
                .setParameter("requestHash", attempt.requestHash())
                .setParameter("totalCount", attempt.totalCount())
                .setParameter("attemptMode", attempt.attemptMode())
                .setParameter("now", attempt.now())
                .setParameter("deadlineAt", attempt.deadlineAt())
                .setParameter("timeLimitSeconds", attempt.timeLimitSeconds())
                .executeUpdate();
    }

    @Override
    public void insertSourceTopics(UUID attemptId, List<UUID> topicIds) {
        if (topicIds.isEmpty()) {
            return;
        }
        entityManager
                .createNativeQuery(
                        """
                        INSERT INTO attempt_source_topics (attempt_id, topic_id)
                        SELECT :attemptId, t FROM unnest(CAST(:topicIds AS uuid[])) t
                        """)
                .setParameter("attemptId", attemptId)
                .setParameter("topicIds", topicIds.toArray(UUID[]::new))
                .executeUpdate();
    }

    @Override
    public void insertGroupSnapshots(UUID attemptId, List<GroupSnapshotRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int n = rows.size();
        UUID[] ids = new UUID[n];
        UUID[] groupIds = new UUID[n];
        UUID[] revisionIds = new UUID[n];
        Integer[] ordinals = new Integer[n];
        Integer[] partNumbers = new Integer[n];
        Integer[] expected = new Integer[n];
        String[] publicJson = new String[n];
        String[] privateJson = new String[n];
        for (int i = 0; i < n; i++) {
            GroupSnapshotRow r = rows.get(i);
            ids[i] = r.id();
            groupIds[i] = r.sourceGroupId();
            revisionIds[i] = r.sourceRevisionId();
            ordinals[i] = r.ordinal();
            partNumbers[i] = r.partNumber();
            expected[i] = r.expectedQuestionCount();
            publicJson[i] = r.publicJson();
            privateJson[i] = r.privateJson();
        }
        entityManager
                .createNativeQuery(
                        """
                        INSERT INTO attempt_group_snapshots (id, attempt_id, source_group_id,
                            source_revision_id, ordinal, schema_version, category, part_number,
                            expected_question_count, public_snapshot, private_snapshot, created_at)
                        SELECT u.id, :attemptId, u.group_id, u.revision_id, u.ordinal, 1, 'TOEIC',
                            u.part_number, u.expected, CAST(u.public_json AS jsonb),
                            CAST(u.private_json AS jsonb), CURRENT_TIMESTAMP
                        FROM unnest(
                            CAST(:ids AS uuid[]),
                            CAST(:groupIds AS uuid[]),
                            CAST(:revisionIds AS uuid[]),
                            CAST(:ordinals AS int[]),
                            CAST(:partNumbers AS int[]),
                            CAST(:expected AS int[]),
                            CAST(:publicJson AS text[]),
                            CAST(:privateJson AS text[]))
                            AS u(id, group_id, revision_id, ordinal, part_number, expected,
                                 public_json, private_json)
                        """)
                .setParameter("attemptId", attemptId)
                .setParameter("ids", ids)
                .setParameter("groupIds", groupIds)
                .setParameter("revisionIds", revisionIds)
                .setParameter("ordinals", ordinals)
                .setParameter("partNumbers", partNumbers)
                .setParameter("expected", expected)
                .setParameter("publicJson", publicJson)
                .setParameter("privateJson", privateJson)
                .executeUpdate();
    }

    @Override
    public void insertQuestionSnapshotsAndEmptyAnswerSlots(
            UUID attemptId, List<QuestionSnapshotRow> rows, Instant now) {
        if (rows.isEmpty()) {
            return;
        }
        int n = rows.size();
        Integer[] positions = new Integer[n];
        UUID[] ids = new UUID[n];
        UUID[] questionIds = new UUID[n];
        UUID[] topicIds = new UUID[n];
        String[] practiceModes = new String[n];
        UUID[] groupSnapshotIds = new UUID[n];
        UUID[] revisionIds = new UUID[n];
        String[] categories = new String[n];
        Integer[] partNumbers = new Integer[n];
        String[] optionOrders = new String[n];
        String[] questionJson = new String[n];
        String[] keyJson = new String[n];
        for (int i = 0; i < n; i++) {
            QuestionSnapshotRow r = rows.get(i);
            positions[i] = r.position();
            ids[i] = r.id();
            questionIds[i] = r.questionId();
            topicIds[i] = r.topicId();
            practiceModes[i] = r.practiceMode();
            groupSnapshotIds[i] = r.groupSnapshotId();
            revisionIds[i] = r.sourceRevisionId();
            categories[i] = r.category();
            partNumbers[i] = r.partNumber();
            optionOrders[i] = r.optionOrder();
            questionJson[i] = r.questionJson();
            keyJson[i] = r.keyJson();
        }
        entityManager
                .createNativeQuery(
                        """
                        WITH inserted_q AS (
                            INSERT INTO attempt_question_snapshots (attempt_id, position, id, question_id,
                                topic_id, question_type_code, practice_mode, prompt, explanation,
                                group_snapshot_id, source_revision_id, category, part_number, display_number,
                                option_order, schema_version, grading_policy_version, question_snapshot,
                                answer_key_snapshot)
                            SELECT :attemptId, u.position, u.id, u.question_id, u.topic_id, 'SINGLE_CHOICE',
                                u.practice_mode, NULL, NULL, u.group_snapshot_id, u.revision_id,
                                u.category, u.part_number, u.position, u.option_order, 1,
                                'SINGLE_CHOICE_V1', CAST(u.question_json AS jsonb), CAST(u.key_json AS jsonb)
                            FROM unnest(
                                CAST(:positions AS int[]),
                                CAST(:ids AS uuid[]),
                                CAST(:questionIds AS uuid[]),
                                CAST(:topicIds AS uuid[]),
                                CAST(:practiceModes AS text[]),
                                CAST(:groupSnapshotIds AS uuid[]),
                                CAST(:revisionIds AS uuid[]),
                                CAST(:categories AS text[]),
                                CAST(:partNumbers AS int[]),
                                CAST(:optionOrders AS text[]),
                                CAST(:questionJson AS text[]),
                                CAST(:keyJson AS text[]))
                                AS u(position, id, question_id, topic_id, practice_mode, group_snapshot_id,
                                     revision_id, category, part_number, option_order, question_json, key_json)
                            RETURNING attempt_id, position, id
                        )
                        INSERT INTO attempt_answers (attempt_id, question_position, snapshot_id,
                            selected_option_id, answered_at, version, is_correct, last_request_id, updated_at)
                        SELECT iq.attempt_id, iq.position, iq.id, NULL, NULL, 0, NULL, NULL, :now
                        FROM inserted_q iq
                        """)
                .setParameter("attemptId", attemptId)
                .setParameter("positions", positions)
                .setParameter("ids", ids)
                .setParameter("questionIds", questionIds)
                .setParameter("topicIds", topicIds)
                .setParameter("practiceModes", practiceModes)
                .setParameter("groupSnapshotIds", groupSnapshotIds)
                .setParameter("revisionIds", revisionIds)
                .setParameter("categories", categories)
                .setParameter("partNumbers", partNumbers)
                .setParameter("optionOrders", optionOrders)
                .setParameter("questionJson", questionJson)
                .setParameter("keyJson", keyJson)
                .setParameter("now", now)
                .executeUpdate();
    }

    @Override
    public void insertOptions(UUID attemptId, List<OptionRow> rows) {
        if (rows.isEmpty()) {
            return;
        }
        int n = rows.size();
        UUID[] ids = new UUID[n];
        Integer[] questionPositions = new Integer[n];
        Integer[] positions = new Integer[n];
        String[] bodies = new String[n];
        UUID[] snapshotIds = new UUID[n];
        UUID[] sourceOptionIds = new UUID[n];
        for (int i = 0; i < n; i++) {
            OptionRow r = rows.get(i);
            ids[i] = r.id();
            questionPositions[i] = r.questionPosition();
            positions[i] = r.position();
            bodies[i] = r.body();
            snapshotIds[i] = r.snapshotId();
            sourceOptionIds[i] = r.sourceOptionId();
        }
        entityManager
                .createNativeQuery(
                        """
                        INSERT INTO attempt_snapshot_options (id, attempt_id, question_position,
                            position, body, is_correct, snapshot_id, label, source_option_id)
                        SELECT u.id, :attemptId, u.question_position, u.position, u.body, NULL,
                            u.snapshot_id, chr(64 + u.position), u.source_option_id
                        FROM unnest(
                            CAST(:ids AS uuid[]),
                            CAST(:questionPositions AS int[]),
                            CAST(:positions AS int[]),
                            CAST(:bodies AS text[]),
                            CAST(:snapshotIds AS uuid[]),
                            CAST(:sourceOptionIds AS uuid[]))
                            AS u(id, question_position, position, body, snapshot_id, source_option_id)
                        """)
                .setParameter("attemptId", attemptId)
                .setParameter("ids", ids)
                .setParameter("questionPositions", questionPositions)
                .setParameter("positions", positions)
                .setParameter("bodies", bodies)
                .setParameter("snapshotIds", snapshotIds)
                .setParameter("sourceOptionIds", sourceOptionIds)
                .executeUpdate();
    }

    @Override
    public void insertMediaRefs(UUID attemptId, Set<UUID> mediaAssetIds) {
        if (mediaAssetIds.isEmpty()) {
            return;
        }
        entityManager
                .createNativeQuery(
                        """
                        INSERT INTO attempt_media_refs (attempt_id, media_asset_id)
                        SELECT :attemptId, m FROM unnest(CAST(:mediaIds AS uuid[])) m
                        ON CONFLICT DO NOTHING
                        """)
                .setParameter("attemptId", attemptId)
                .setParameter("mediaIds", mediaAssetIds.toArray(UUID[]::new))
                .executeUpdate();
    }
}
