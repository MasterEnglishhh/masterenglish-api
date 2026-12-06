package com.masterenglish.api.common.events;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Synchronous questions answered by the practice module (practice/CONTRACT.md section 2.1, brief
 * T2).
 */
@Component
public class PracticeEvents {

    private final ModuleEvents events;

    PracticeEvents(ModuleEvents events) {
        this.events = events;
    }

    /**
     * Loads and validates every published source needed to seal one attempt. Must run inside the
     * caller's transaction: source rows stay FOR SHARE locked until the caller commits.
     *
     * @throws com.masterenglish.api.common.error.BusinessException RESOURCE_NOT_FOUND (set or topic
     *     not visible), NO_ELIGIBLE_QUESTIONS, INSUFFICIENT_QUESTIONS (requestedCount,
     *     availableCount)
     */
    public SealSource prepareSeal(UUID requestId, SealRequest request) {
        return events.request(reply -> new SealRequested(requestId, request, reply));
    }

    public Map<UUID, MistakeAvailability> assessMistakeSources(List<MistakeQuestionRef> questions) {
        return events.request(
                reply -> new MistakeAvailabilityRequested(List.copyOf(questions), reply));
    }

    public MistakeSealResult prepareMistakeSeal(
            UUID requestId, String category, List<UUID> questionIds) {
        return events.request(
                reply ->
                        new MistakeSealRequested(
                                requestId, category, List.copyOf(questionIds), reply));
    }

    public record MistakeQuestionRef(UUID questionId, String category) {}

    public record MistakeAvailability(boolean canPractice, String unavailableReason) {}

    public record MistakeAvailabilityRequested(
            List<MistakeQuestionRef> questions, EventReply<Map<UUID, MistakeAvailability>> reply) {}

    public record MistakeSealRequested(
            UUID requestId,
            String category,
            List<UUID> questionIds,
            EventReply<MistakeSealResult> reply) {}

    public record MistakeSealResult(
            SealSource source, List<UUID> unavailableQuestionIds, int expandedQuestionCount) {
        public MistakeSealResult {
            unavailableQuestionIds = List.copyOf(unavailableQuestionIds);
        }
    }

    public record SealRequested(
            UUID requestId, SealRequest request, EventReply<SealSource> reply) {}

    public sealed interface SealRequest permits PracticeSetSeal, TopicSeal {}

    public record PracticeSetSeal(
            UUID practiceSetId, UUID learnerId, Integer questionCount, List<Integer> partNumbers)
            implements SealRequest {
        public PracticeSetSeal {
            partNumbers = partNumbers == null ? List.of() : List.copyOf(partNumbers);
        }

        public PracticeSetSeal(UUID practiceSetId) {
            this(practiceSetId, null, null, List.of());
        }

        public PracticeSetSeal(UUID practiceSetId, UUID learnerId, Integer questionCount) {
            this(practiceSetId, learnerId, questionCount, List.of());
        }
    }

    /** GRAMMAR_TOPIC (one topic) or MIXED_GRAMMAR (2..10 topics); questionCount 1..100. */
    public record TopicSeal(List<UUID> topicIds, int questionCount) implements SealRequest {
        public TopicSeal {
            topicIds = List.copyOf(topicIds);
        }
    }

    /** Ordered, validated sources. PRIVATE parts are marked; never expose this type over HTTP. */
    public record SealSource(
            UUID practiceSetId,
            UUID sourceRevisionId,
            String category,
            Integer partNumber,
            Integer timeLimitSeconds,
            List<SealGroup> groups,
            List<SealQuestion> questions) {
        public SealSource {
            groups = List.copyOf(groups);
            questions = List.copyOf(questions);
        }
    }

    /**
     * One grouped stimulus unit (TOEIC Parts 3, 4, 6, 7). {@code materials} contains both
     * BEFORE_SUBMIT and AFTER_SUBMIT (PRIVATE) materials.
     */
    public record SealGroup(
            UUID groupId,
            UUID sourceRevisionId,
            int ordinal,
            Integer partNumber,
            String groupType,
            String title,
            int expectedQuestionCount,
            Integer speakerCount,
            Map<String, Integer> blankDisplayNumbers,
            List<SealMaterial> materials) {
        public SealGroup {
            blankDisplayNumbers = Map.copyOf(blankDisplayNumbers);
            materials = List.copyOf(materials);
        }
    }

    /**
     * One material attached to a group or question. {@code bodyJson} is the MaterialV1 "body"
     * object (docs/m05/02 section 3) as raw JSON text. Materials with {@code visibility =
     * AFTER_SUBMIT} are PRIVATE.
     */
    public record SealMaterial(
            String materialKey,
            String materialType,
            String visibility,
            int position,
            UUID mediaAssetId,
            String bodyJson) {}

    /**
     * One sealed question source. PRIVATE fields: {@code correctSourceOptionId}, {@code
     * explanation}, {@code evidence}, {@code promptTranscript}, and {@code options[].body} when
     * {@code optionDisplay = LABEL_ONLY}.
     */
    public record SealQuestion(
            UUID questionId,
            UUID sourceRevisionId,
            int displayNumber,
            UUID groupId,
            Integer groupPosition,
            String category,
            Integer partNumber,
            String questionTypeCode,
            String practiceMode,
            String questionKind,
            String optionOrder,
            String optionDisplay,
            String blankKey,
            String prompt,
            String insertSentence,
            List<SealRef> refs,
            List<SealMaterial> materials,
            List<SealOption> options,
            UUID correctSourceOptionId,
            String explanation,
            List<SealRef> evidence,
            SealSpoken promptTranscript,
            UUID attributedTopicId,
            Set<UUID> topicIds,
            Set<UUID> wordSenseIds) {
        public SealQuestion {
            refs = List.copyOf(refs);
            materials = List.copyOf(materials);
            options = List.copyOf(options);
            evidence = List.copyOf(evidence);
            topicIds = Set.copyOf(topicIds);
            wordSenseIds = Set.copyOf(wordSenseIds);
        }
    }

    /** {@code body} is PRIVATE when the owning question has {@code optionDisplay = LABEL_ONLY}. */
    public record SealOption(
            UUID sourceOptionId, int position, String label, String body, String speaker) {}

    public record SealRef(String materialKey, String anchor) {}

    /** PRIVATE spoken prompt transcript (TOEIC Part 2 only). */
    public record SealSpoken(String speaker, String text) {}

    public DashboardPracticeTargets dashboardPracticeTargets(UUID user, List<Integer> rankedParts) {
        return events.request(
                reply -> new DashboardPracticeRequested(user, List.copyOf(rankedParts), reply));
    }

    public record DashboardPracticeTargets(Integer toeicPart, boolean vocabularyAvailable) {}

    public record DashboardPracticeRequested(
            UUID user, List<Integer> rankedParts, EventReply<DashboardPracticeTargets> reply) {}
}
