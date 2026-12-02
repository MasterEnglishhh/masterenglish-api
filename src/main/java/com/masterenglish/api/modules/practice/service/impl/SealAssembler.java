package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.BoundedCache;
import com.masterenglish.api.common.events.PracticeEvents.SealGroup;
import com.masterenglish.api.common.events.PracticeEvents.SealMaterial;
import com.masterenglish.api.common.events.PracticeEvents.SealOption;
import com.masterenglish.api.common.events.PracticeEvents.SealQuestion;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.SealSpoken;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Pure assembler from validated raw units to immutable {@link SealSource} (brief T2 §3.M5). */
final class SealAssembler {

    private static final BoundedCache<String, Set<String>> TRANSCRIPT_SPEAKERS_CACHE =
            new BoundedCache<>();

    private SealAssembler() {}

    static SealSource assemble(
            UUID practiceSetId,
            UUID sourceRevisionId,
            String category,
            Integer partNumber,
            Integer timeLimitSeconds,
            List<RawUnit> units,
            ObjectMapper objectMapper) {
        List<SealGroup> groups = new ArrayList<>();
        List<SealQuestion> questions = new ArrayList<>();

        int groupOrdinal = 0;
        int displayNumber = 0;

        for (RawUnit unit : units) {
            RawGroup rawGroup = unit.group();
            Map<String, Integer> blankDisplayNumbers = new LinkedHashMap<>();

            for (RawQuestion rq : unit.questions()) {
                displayNumber++;
                if (rawGroup != null
                        && Objects.equals(rawGroup.partNumber(), 6)
                        && rq.blankKey() != null) {
                    blankDisplayNumbers.put(rq.blankKey(), displayNumber);
                }
                questions.add(toSealQuestion(rq, displayNumber));
            }

            if (rawGroup != null) {
                groupOrdinal++;
                Integer speakerCount =
                        Objects.equals(rawGroup.partNumber(), 3)
                                ? countSpeakers(rawGroup.materials(), objectMapper)
                                : null;
                groups.add(
                        new SealGroup(
                                rawGroup.groupId(),
                                rawGroup.revisionId(),
                                groupOrdinal,
                                rawGroup.partNumber(),
                                rawGroup.groupType(),
                                rawGroup.title(),
                                unit.questions().size(),
                                speakerCount,
                                Objects.equals(rawGroup.partNumber(), 6)
                                        ? blankDisplayNumbers
                                        : Map.of(),
                                toSealMaterials(rawGroup.materials())));
            }
        }

        return new SealSource(
                practiceSetId,
                sourceRevisionId,
                category,
                partNumber,
                timeLimitSeconds,
                groups,
                questions);
    }

    private static SealQuestion toSealQuestion(RawQuestion rq, int displayNumber) {
        String optionDisplay =
                ("TOEIC".equals(rq.category())
                                && rq.partNumber() != null
                                && (rq.partNumber() == 1 || rq.partNumber() == 2))
                        ? "LABEL_ONLY"
                        : "TEXT";

        List<RawOption> sortedOptions =
                optionsSorted(rq.options())
                        ? rq.options()
                        : rq.options().stream()
                                .sorted(Comparator.comparingInt(RawOption::position))
                                .toList();

        List<SealOption> options = new ArrayList<>(sortedOptions.size());
        UUID correctOptionId = null;
        for (RawOption opt : sortedOptions) {
            String label = String.valueOf((char) ('A' + opt.position() - 1));
            options.add(new SealOption(opt.id(), opt.position(), label, opt.body(), opt.speaker()));
            if (opt.correct()) {
                correctOptionId = opt.id();
            }
        }

        SealSpoken promptTranscript =
                rq.promptTranscript() != null
                        ? new SealSpoken(rq.promptSpeaker(), rq.promptTranscript())
                        : null;

        return new SealQuestion(
                rq.questionId(),
                rq.revisionId(),
                displayNumber,
                rq.groupId(),
                rq.groupPosition(),
                rq.category(),
                rq.partNumber(),
                rq.questionTypeCode(),
                rq.practiceMode(),
                rq.questionKind() != null ? rq.questionKind() : "STANDARD",
                rq.optionOrder(),
                optionDisplay,
                rq.blankKey(),
                rq.prompt(),
                rq.insertSentence(),
                rq.refs(),
                toSealMaterials(rq.materials()),
                options,
                correctOptionId,
                rq.explanation(),
                rq.evidence(),
                promptTranscript,
                rq.attributedTopicId(),
                rq.topicIds(),
                rq.wordSenseIds());
    }

    private static List<SealMaterial> toSealMaterials(List<RawMaterial> materials) {
        if (materials.isEmpty()) {
            return List.of();
        }
        List<RawMaterial> ordered =
                materialsSorted(materials)
                        ? materials
                        : materials.stream()
                                .sorted(Comparator.comparingInt(RawMaterial::position))
                                .toList();
        List<SealMaterial> out = new ArrayList<>(ordered.size());
        for (RawMaterial m : ordered) {
            out.add(
                    new SealMaterial(
                            m.materialKey(),
                            m.materialType(),
                            m.visibility(),
                            m.position(),
                            m.mediaAssetId(),
                            m.bodyJson()));
        }
        return out;
    }

    private static boolean optionsSorted(List<RawOption> options) {
        for (int i = 1; i < options.size(); i++) {
            if (options.get(i - 1).position() > options.get(i).position()) {
                return false;
            }
        }
        return true;
    }

    private static boolean materialsSorted(List<RawMaterial> materials) {
        for (int i = 1; i < materials.size(); i++) {
            if (materials.get(i - 1).position() > materials.get(i).position()) {
                return false;
            }
        }
        return true;
    }

    private static Integer countSpeakers(List<RawMaterial> materials, ObjectMapper objectMapper) {
        Set<String> firstSpeakers = null;
        Set<String> combined = null;
        for (RawMaterial m : materials) {
            if (!"TRANSCRIPT".equals(m.materialType()) || m.bodyJson() == null) {
                continue;
            }
            Set<String> speakers =
                    TRANSCRIPT_SPEAKERS_CACHE.getOrCompute(
                            m.bodyJson(), json -> extractSpeakers(json, objectMapper));
            if (firstSpeakers == null) {
                firstSpeakers = speakers;
            } else {
                if (combined == null) {
                    combined = new HashSet<>(firstSpeakers);
                }
                combined.addAll(speakers);
            }
        }
        if (combined != null) {
            return combined.size();
        }
        return firstSpeakers != null ? firstSpeakers.size() : 0;
    }

    private static Set<String> extractSpeakers(String bodyJson, ObjectMapper objectMapper) {
        try {
            JsonNode segments = objectMapper.readTree(bodyJson).path("segments");
            if (!segments.isArray()) {
                return Set.of();
            }
            Set<String> speakers = new HashSet<>();
            for (JsonNode seg : segments) {
                if ("speech".equals(seg.path("type").asText(""))) {
                    String speaker = seg.path("speaker").asText("");
                    if (SourceIntegrityValidator.isConversationSpeaker(speaker)) {
                        speakers.add(speaker);
                    }
                }
            }
            return Set.copyOf(speakers);
        } catch (JsonProcessingException ignored) {
            // Already validated by SourceIntegrityValidator
            return Set.of();
        }
    }
}
