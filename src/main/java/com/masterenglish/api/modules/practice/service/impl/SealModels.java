package com.masterenglish.api.modules.practice.service.impl;

import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Package-private intermediate models passed from DB load to validator and assembler. */
final class SealModels {

    private SealModels() {}

    record RawUnit(UUID unitId, RawGroup group, List<RawQuestion> questions) {}

    record RawGroup(
            UUID groupId,
            UUID revisionId,
            String category,
            Integer partNumber,
            String groupType,
            String title,
            boolean visible,
            List<RawMaterial> materials) {}

    record RawQuestion(
            UUID questionId,
            UUID revisionId,
            String category,
            Integer partNumber,
            UUID groupId,
            Integer groupPosition,
            String questionTypeCode,
            String practiceMode,
            String difficulty,
            String questionKind,
            String optionOrder,
            String blankKey,
            String prompt,
            String insertSentence,
            String promptSpeaker,
            String promptTranscript,
            String explanation,
            List<SealRef> refs,
            List<SealRef> evidence,
            boolean visible,
            Set<UUID> topicIds,
            Set<UUID> wordSenseIds,
            UUID attributedTopicId,
            List<RawOption> options,
            List<RawMaterial> materials) {}

    record RawOption(UUID id, int position, String body, String speaker, boolean correct) {}

    record RawMaterial(
            String materialKey,
            String materialType,
            String visibility,
            int position,
            UUID mediaAssetId,
            String bodyJson) {}
}
