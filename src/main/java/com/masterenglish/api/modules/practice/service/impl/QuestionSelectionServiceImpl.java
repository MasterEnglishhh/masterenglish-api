package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.TopicSeal;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository.SealUnitRow;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository.GrammarCandidateRow;
import com.masterenglish.api.modules.practice.repository.QuestionRepository.SealGroupRow;
import com.masterenglish.api.modules.practice.repository.QuestionRepository.SealMaterialRow;
import com.masterenglish.api.modules.practice.repository.QuestionRepository.SealQuestionRow;
import com.masterenglish.api.modules.practice.repository.QuestionRepository.ToeicUnitRow;
import com.masterenglish.api.modules.practice.service.QuestionSelectionService;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import com.masterenglish.api.modules.practice.service.impl.SelectionPlanner.Candidate;
import com.masterenglish.api.modules.practice.service.impl.SelectionPlanner.Selection;
import com.masterenglish.api.modules.practice.service.impl.ToeicUnitPlanner.Unit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class QuestionSelectionServiceImpl implements QuestionSelectionService {

    private static final UUID NIL = new UUID(0L, 0L);

    private final PracticeSetRepository practiceSets;
    private final QuestionRepository questions;
    private final ContentEvents contentEvents;
    private final GrammarEvents grammarEvents;
    private final ObjectMapper objectMapper;
    private final SourceIntegrityValidator validator;

    public QuestionSelectionServiceImpl(
            PracticeSetRepository practiceSets,
            QuestionRepository questions,
            ContentEvents contentEvents,
            GrammarEvents grammarEvents,
            ObjectMapper objectMapper) {
        this.practiceSets = practiceSets;
        this.questions = questions;
        this.contentEvents = contentEvents;
        this.grammarEvents = grammarEvents;
        this.objectMapper = objectMapper;
        this.validator = new SourceIntegrityValidator(objectMapper);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SealSource prepareSeal(UUID requestId, SealRequest request) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(request, "request must not be null");
        return switch (request) {
            case PracticeSetSeal setSeal -> preparePracticeSet(requestId, setSeal.practiceSetId());
            case TopicSeal topicSeal -> prepareTopicSeal(requestId, topicSeal);
        };
    }

    private SealSource preparePracticeSet(UUID requestId, UUID practiceSetId) {
        List<SealUnitRow> rows = practiceSets.findSealUnits(practiceSetId);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Practice set not found.");
        }
        SealUnitRow header = rows.get(0);
        if ("FIXED".equals(header.getSelectionMode())) {
            return prepareFixedSet(header, rows);
        }
        return prepareDynamicSet(requestId, header);
    }

    private SealSource prepareFixedSet(SealUnitRow header, List<SealUnitRow> rows) {
        List<PlannedSlot> slots = new ArrayList<>();
        Set<UUID> groupIds = new LinkedHashSet<>();
        Set<UUID> questionIds = new LinkedHashSet<>();

        for (SealUnitRow row : rows) {
            if (row.getGroupId() != null) {
                groupIds.add(row.getGroupId());
                slots.add(new PlannedSlot(row.getGroupId(), true, null));
            } else if (row.getQuestionId() != null) {
                questionIds.add(row.getQuestionId());
                slots.add(new PlannedSlot(row.getQuestionId(), false, null));
            }
        }

        LoadedSources loaded = loadSources(groupIds, questionIds);
        int requestedCount = countFixedRequested(slots, loaded);

        return validateAndAssemble(
                header.getSetId(),
                header.getSetRevisionId(),
                header.getCategory(),
                header.getSetPartNumber(),
                header.getTimeLimitSeconds(),
                slots,
                loaded,
                requestedCount);
    }

    private SealSource prepareDynamicSet(UUID requestId, SealUnitRow header) {
        JsonNode config = parseConfig(header.getSelectionConfig());
        int questionCount = config.path("questionCount").asInt(-1);
        if (questionCount < 1) {
            throw new IllegalStateException(
                    "Invalid dynamic selection_config questionCount for set " + header.getSetId());
        }

        return switch (header.getCategory()) {
            case "TOEIC" -> prepareDynamicToeic(requestId, header, config, questionCount);
            case "VOCABULARY" -> prepareDynamicVocabulary(requestId, header, config, questionCount);
            case "GRAMMAR" -> prepareDynamicGrammar(requestId, header, config, questionCount);
            default ->
                    throw new IllegalStateException(
                            "Unsupported practice set category: " + header.getCategory());
        };
    }

    private SealSource prepareDynamicToeic(
            UUID requestId, SealUnitRow header, JsonNode config, int questionCount) {
        List<Integer> partNumbers = new ArrayList<>();
        JsonNode partsNode = config.path("partNumbers");
        if (partsNode.isArray()) {
            for (JsonNode p : partsNode) {
                if (p.isInt()) {
                    partNumbers.add(p.asInt());
                }
            }
        }
        if (partNumbers.isEmpty()) {
            log.error(
                    "Invalid TOEIC dynamic set configuration (empty partNumbers): practiceSetId={}",
                    header.getSetId());
            throw new IllegalStateException(
                    "Invalid dynamic selection_config partNumbers for set " + header.getSetId());
        }
        String difficulty =
                config.hasNonNull("difficulty") ? config.path("difficulty").asText() : null;

        List<ToeicUnitRow> rawUnits = questions.findToeicUnits(partNumbers, difficulty);
        List<Unit> eligible =
                rawUnits.stream()
                        .filter(u -> u.getAllVisible() && u.getDifficultyMatches())
                        .map(
                                u ->
                                        new Unit(
                                                u.getUnitId(),
                                                u.getGrouped(),
                                                u.getPartNumber(),
                                                u.getSize()))
                        .toList();

        List<Unit> chosen = ToeicUnitPlanner.plan(requestId, questionCount, partNumbers, eligible);

        List<PlannedSlot> slots = new ArrayList<>(chosen.size());
        Set<UUID> groupIds = new LinkedHashSet<>();
        Set<UUID> questionIds = new LinkedHashSet<>();
        for (Unit u : chosen) {
            slots.add(new PlannedSlot(u.unitId(), u.grouped(), null));
            if (u.grouped()) {
                groupIds.add(u.unitId());
            } else {
                questionIds.add(u.unitId());
            }
        }

        LoadedSources loaded = loadSources(groupIds, questionIds);
        return validateAndAssemble(
                header.getSetId(),
                header.getSetRevisionId(),
                "TOEIC",
                header.getSetPartNumber(),
                header.getTimeLimitSeconds(),
                slots,
                loaded,
                questionCount);
    }

    private SealSource prepareDynamicVocabulary(
            UUID requestId, SealUnitRow header, JsonNode config, int questionCount) {
        UUID deckId = header.getDeckId();
        List<UUID> senseIds = readUuidList(config.path("wordSenseIds"));

        boolean hasDeck = deckId != null;
        boolean hasSenses = !senseIds.isEmpty();
        if (hasDeck == hasSenses) {
            log.error(
                    "Invalid VOCABULARY dynamic set configuration: practiceSetId={}",
                    header.getSetId());
            throw new IllegalStateException(
                    "DYNAMIC VOCABULARY set must specify exactly one of deck_id or wordSenseIds");
        }

        List<UUID> candidates =
                questions.findVocabularyCandidates(
                        hasDeck ? deckId : null, hasSenses ? senseIds : List.of(NIL));
        if (candidates.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.NO_ELIGIBLE_QUESTIONS,
                    "No eligible questions.",
                    Map.of("requestedCount", questionCount, "availableCount", 0));
        }

        List<UUID> ordered =
                candidates.stream()
                        .distinct()
                        .sorted(
                                Comparator.comparing(
                                                (UUID id) ->
                                                        SelectionPlanner.orderKey(requestId, id))
                                        .thenComparing(UUID::toString))
                        .toList();

        if (ordered.size() < questionCount) {
            throw new BusinessException(
                    ErrorCode.INSUFFICIENT_QUESTIONS,
                    "Not enough eligible questions.",
                    Map.of("requestedCount", questionCount, "availableCount", ordered.size()));
        }

        List<UUID> chosenIds = ordered.subList(0, questionCount);
        List<PlannedSlot> slots =
                chosenIds.stream().map(id -> new PlannedSlot(id, false, null)).toList();

        LoadedSources loaded = loadSources(Set.of(), chosenIds);
        return validateAndAssemble(
                header.getSetId(),
                header.getSetRevisionId(),
                "VOCABULARY",
                null,
                header.getTimeLimitSeconds(),
                slots,
                loaded,
                questionCount);
    }

    private SealSource prepareDynamicGrammar(
            UUID requestId, SealUnitRow header, JsonNode config, int questionCount) {
        UUID topicId = header.getTopicId();
        List<UUID> configTopics = readUuidList(config.path("grammarTopicIds"));

        boolean hasSingle = topicId != null;
        boolean hasMulti = !configTopics.isEmpty();
        if (hasSingle == hasMulti) {
            log.error(
                    "Invalid GRAMMAR dynamic set configuration: practiceSetId={}",
                    header.getSetId());
            throw new IllegalStateException(
                    "DYNAMIC GRAMMAR set must specify exactly one of topic_id or grammarTopicIds");
        }

        List<UUID> topicIds = hasSingle ? List.of(topicId) : configTopics;
        return sealGrammarTopics(
                requestId,
                header.getSetId(),
                header.getSetRevisionId(),
                header.getTimeLimitSeconds(),
                topicIds,
                questionCount);
    }

    private SealSource prepareTopicSeal(UUID requestId, TopicSeal topicSeal) {
        return sealGrammarTopics(
                requestId, null, null, null, topicSeal.topicIds(), topicSeal.questionCount());
    }

    private SealSource sealGrammarTopics(
            UUID requestId,
            UUID practiceSetId,
            UUID sourceRevisionId,
            Integer timeLimitSeconds,
            List<UUID> topicIds,
            int questionCount) {
        if (topicIds == null || topicIds.isEmpty()) {
            throw new IllegalArgumentException("topicIds must not be empty");
        }
        for (UUID tid : topicIds) {
            if (!grammarEvents.isVisibleTopic(tid)) {
                throw new BusinessException(
                        ErrorCode.RESOURCE_NOT_FOUND, "Grammar topic not found.");
            }
        }

        List<GrammarCandidateRow> candidateRows = questions.findGrammarCandidates(topicIds);
        List<Candidate> candidates =
                candidateRows.stream()
                        .map(r -> new Candidate(r.getQuestionId(), toUuidSet(r.getTopicIds())))
                        .toList();

        List<Selection> selections =
                SelectionPlanner.plan(requestId, topicIds, questionCount, candidates);

        List<PlannedSlot> slots = new ArrayList<>(selections.size());
        Set<UUID> questionIds = new LinkedHashSet<>();
        for (Selection sel : selections) {
            slots.add(new PlannedSlot(sel.questionId(), false, sel.attributedTopicId()));
            questionIds.add(sel.questionId());
        }

        LoadedSources loaded = loadSources(Set.of(), questionIds);
        return validateAndAssemble(
                practiceSetId,
                sourceRevisionId,
                "GRAMMAR",
                null,
                timeLimitSeconds,
                slots,
                loaded,
                questionCount);
    }

    private LoadedSources loadSources(Collection<UUID> groupIds, Collection<UUID> questionIds) {
        // S2: FOR SHARE OF g ORDER BY g.id (skipped if no groups)
        Map<UUID, SealGroupRow> groupRows = new HashMap<>();
        if (!groupIds.isEmpty()) {
            for (SealGroupRow g : questions.findSealGroups(groupIds)) {
                groupRows.put(g.getGroupId(), g);
            }
        }

        // S3: FOR SHARE OF q ORDER BY q.id (skipped if both empty)
        Map<UUID, SealQuestionRow> standaloneQuestions = new HashMap<>();
        Map<UUID, List<SealQuestionRow>> groupQuestions = new HashMap<>();
        Set<UUID> allLoadedQuestionIds = new LinkedHashSet<>();

        if (!questionIds.isEmpty() || !groupIds.isEmpty()) {
            Collection<UUID> qParam = questionIds.isEmpty() ? List.of(NIL) : questionIds;
            Collection<UUID> gParam = groupIds.isEmpty() ? List.of(NIL) : groupIds;
            for (SealQuestionRow q : questions.findSealQuestions(qParam, gParam)) {
                allLoadedQuestionIds.add(q.getQuestionId());
                if (q.getGroupId() != null) {
                    groupQuestions.computeIfAbsent(q.getGroupId(), k -> new ArrayList<>()).add(q);
                } else {
                    standaloneQuestions.put(q.getQuestionId(), q);
                }
            }
            for (List<SealQuestionRow> list : groupQuestions.values()) {
                list.sort(
                        Comparator.comparingInt(
                                q -> q.getGroupPosition() != null ? q.getGroupPosition() : 0));
            }
        }

        // S4: materials (group + question)
        Map<UUID, List<RawMaterial>> groupMaterials = new HashMap<>();
        Map<UUID, List<RawMaterial>> questionMaterials = new HashMap<>();
        Set<UUID> mediaIds = new LinkedHashSet<>();

        if (!groupIds.isEmpty() || !allLoadedQuestionIds.isEmpty()) {
            Collection<UUID> gParam = groupIds.isEmpty() ? List.of(NIL) : groupIds;
            Collection<UUID> qParam =
                    allLoadedQuestionIds.isEmpty() ? List.of(NIL) : allLoadedQuestionIds;
            for (SealMaterialRow m : questions.findSealMaterials(gParam, qParam)) {
                RawMaterial rm =
                        new RawMaterial(
                                m.getMaterialKey(),
                                m.getMaterialType(),
                                m.getVisibility(),
                                m.getPosition(),
                                m.getMediaAssetId(),
                                m.getBodyJson());
                if (m.getMediaAssetId() != null) {
                    mediaIds.add(m.getMediaAssetId());
                }
                if ("GROUP".equals(m.getOwnerKind())) {
                    groupMaterials.computeIfAbsent(m.getOwnerId(), k -> new ArrayList<>()).add(rm);
                } else {
                    questionMaterials
                            .computeIfAbsent(m.getOwnerId(), k -> new ArrayList<>())
                            .add(rm);
                }
            }
        }

        // C1: ContentEvents.describeMedia (skipped if no mediaIds)
        Map<UUID, MediaDescriptor> media =
                mediaIds.isEmpty() ? Map.of() : contentEvents.describeMedia(mediaIds);

        return new LoadedSources(
                groupRows,
                standaloneQuestions,
                groupQuestions,
                groupMaterials,
                questionMaterials,
                media);
    }

    private SealSource validateAndAssemble(
            UUID practiceSetId,
            UUID sourceRevisionId,
            String category,
            Integer partNumber,
            Integer timeLimitSeconds,
            List<PlannedSlot> slots,
            LoadedSources loaded,
            int requestedCount) {
        List<RawUnit> validUnits = new ArrayList<>();
        int validQuestionCount = 0;

        for (PlannedSlot slot : slots) {
            RawUnit unit = buildUnit(slot, loaded);
            if (unit == null) {
                log.error(
                        "Source unit missing or invisible: practiceSetId={}, unitId={}",
                        practiceSetId,
                        slot.unitId());
                continue;
            }
            List<String> violations = validator.validateUnit(unit, loaded.media());
            if (!violations.isEmpty()) {
                log.error(
                        "Source unit failed integrity check: practiceSetId={}, unitId={}, rules={}",
                        practiceSetId,
                        slot.unitId(),
                        violations);
                continue;
            }
            validUnits.add(unit);
            validQuestionCount += unit.questions().size();
        }

        if (validQuestionCount == 0) {
            throw new BusinessException(
                    ErrorCode.NO_ELIGIBLE_QUESTIONS,
                    "No eligible questions.",
                    Map.of("requestedCount", requestedCount, "availableCount", 0));
        }
        if (validQuestionCount < requestedCount) {
            throw new BusinessException(
                    ErrorCode.INSUFFICIENT_QUESTIONS,
                    "Not enough eligible questions.",
                    Map.of("requestedCount", requestedCount, "availableCount", validQuestionCount));
        }

        if (validQuestionCount > SourceIntegrityValidator.MAX_SEAL_QUESTIONS) {
            log.error(
                    "Sealed question count exceeds limit (V-17): practiceSetId={}, count={}",
                    practiceSetId,
                    validQuestionCount);
        }
        validator.validateTotalCount(validQuestionCount);

        return SealAssembler.assemble(
                practiceSetId,
                sourceRevisionId,
                category,
                partNumber,
                timeLimitSeconds,
                validUnits,
                objectMapper);
    }

    private RawUnit buildUnit(PlannedSlot slot, LoadedSources loaded) {
        if (slot.grouped()) {
            SealGroupRow g = loaded.groupRows().get(slot.unitId());
            if (g == null || !g.getVisible()) {
                return null;
            }
            List<SealQuestionRow> qRows =
                    loaded.groupQuestions().getOrDefault(slot.unitId(), List.of());
            if (qRows.isEmpty() || qRows.stream().anyMatch(q -> !q.getVisible())) {
                return null;
            }
            RawGroup rawGroup =
                    new RawGroup(
                            g.getGroupId(),
                            g.getRevisionId(),
                            g.getCategory(),
                            g.getPartNumber(),
                            g.getGroupType(),
                            g.getTitle(),
                            g.getVisible(),
                            loaded.groupMaterials().getOrDefault(g.getGroupId(), List.of()));
            List<RawQuestion> rawQuestions =
                    qRows.stream()
                            .map(q -> toRawQuestion(q, null, loaded.questionMaterials()))
                            .toList();
            return new RawUnit(g.getGroupId(), rawGroup, rawQuestions);
        } else {
            SealQuestionRow q = loaded.standaloneQuestions().get(slot.unitId());
            if (q == null || !q.getVisible()) {
                return null;
            }
            RawQuestion rawQuestion =
                    toRawQuestion(q, slot.attributedTopicId(), loaded.questionMaterials());
            return new RawUnit(q.getQuestionId(), null, List.of(rawQuestion));
        }
    }

    private RawQuestion toRawQuestion(
            SealQuestionRow q,
            UUID attributedTopicId,
            Map<UUID, List<RawMaterial>> questionMaterials) {
        return new RawQuestion(
                q.getQuestionId(),
                q.getRevisionId(),
                q.getCategory(),
                q.getPartNumber(),
                q.getGroupId(),
                q.getGroupPosition(),
                q.getQuestionTypeCode(),
                q.getPracticeMode(),
                q.getDifficulty(),
                q.getQuestionKind(),
                q.getOptionOrder(),
                q.getBlankKey(),
                q.getPrompt(),
                q.getInsertSentence(),
                q.getPromptSpeaker(),
                q.getPromptTranscript(),
                q.getExplanation(),
                parseRefs(q.getRefsJson()),
                parseRefs(q.getEvidenceJson()),
                q.getVisible(),
                toUuidSet(q.getTopicIds()),
                toUuidSet(q.getWordSenseIds()),
                attributedTopicId,
                parseOptions(q.getOptionsJson()),
                questionMaterials.getOrDefault(q.getQuestionId(), List.of()));
    }

    private int countFixedRequested(List<PlannedSlot> slots, LoadedSources loaded) {
        int total = 0;
        for (PlannedSlot slot : slots) {
            if (slot.grouped()) {
                int groupSize =
                        loaded.groupQuestions().getOrDefault(slot.unitId(), List.of()).size();
                total += Math.max(groupSize, 1);
            } else {
                total += 1;
            }
        }
        return total;
    }

    private List<SealRef> parseRefs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode arr = objectMapper.readTree(json);
            if (!arr.isArray()) {
                return List.of();
            }
            List<SealRef> out = new ArrayList<>(arr.size());
            for (JsonNode n : arr) {
                String key = n.path("material_key").asText(null);
                String anchor = n.hasNonNull("anchor") ? n.path("anchor").asText() : null;
                if (key != null) {
                    out.add(new SealRef(key, anchor));
                }
            }
            return out;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed refs/evidence JSON", e);
        }
    }

    private List<RawOption> parseOptions(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            JsonNode arr = objectMapper.readTree(json);
            if (!arr.isArray()) {
                return List.of();
            }
            List<RawOption> out = new ArrayList<>(arr.size());
            for (JsonNode n : arr) {
                out.add(
                        new RawOption(
                                UUID.fromString(n.path("id").asText()),
                                n.path("position").asInt(),
                                n.path("body").asText(),
                                n.hasNonNull("speaker") ? n.path("speaker").asText() : null,
                                n.path("correct").asBoolean()));
            }
            return out;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed options JSON", e);
        }
    }

    private JsonNode parseConfig(String json) {
        if (json == null || json.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed practice set selection_config", e);
        }
    }

    private static List<UUID> readUuidList(JsonNode node) {
        if (!node.isArray()) {
            return List.of();
        }
        List<UUID> out = new ArrayList<>(node.size());
        for (JsonNode n : node) {
            if (n.isTextual()) {
                out.add(UUID.fromString(n.asText()));
            }
        }
        return out;
    }

    private static Set<UUID> toUuidSet(UUID[] array) {
        if (array == null || array.length == 0) {
            return Set.of();
        }
        return new LinkedHashSet<>(Arrays.asList(array));
    }

    private record PlannedSlot(UUID unitId, boolean grouped, UUID attributedTopicId) {}

    private record LoadedSources(
            Map<UUID, SealGroupRow> groupRows,
            Map<UUID, SealQuestionRow> standaloneQuestions,
            Map<UUID, List<SealQuestionRow>> groupQuestions,
            Map<UUID, List<RawMaterial>> groupMaterials,
            Map<UUID, List<RawMaterial>> questionMaterials,
            Map<UUID, MediaDescriptor> media) {}
}
