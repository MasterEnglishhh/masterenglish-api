package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.BoundedCache;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.StaleSealSelectionException;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.LearningEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealRef;
import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.TopicSeal;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetAvailabilityResponse;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetAvailabilityResponse.Status;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository.FixedSealVersionRow;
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
import com.masterenglish.api.modules.practice.service.impl.ToeicUnitPlanner.Unit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class QuestionSelectionServiceImpl implements QuestionSelectionService {

    private static final UUID NIL = new UUID(0L, 0L);
    static final int MAX_BACKFILL_ROUNDS = 20;

    private final PracticeSetRepository practiceSets;
    private final QuestionRepository questions;
    private final ContentEvents contentEvents;
    private final GrammarEvents grammarEvents;
    private final LearningEvents learningEvents;
    private final ObjectMapper objectMapper;
    private final SourceIntegrityValidator validator;
    private final BoundedCache<String, List<SealRef>> refsCache = new BoundedCache<>();
    private final BoundedCache<String, List<RawOption>> optionsCache = new BoundedCache<>();
    private final BoundedCache<UUID, CachedFixedSeal> fixedSealCache = new BoundedCache<>();

    public QuestionSelectionServiceImpl(
            PracticeSetRepository practiceSets,
            QuestionRepository questions,
            ContentEvents contentEvents,
            GrammarEvents grammarEvents,
            LearningEvents learningEvents,
            ObjectMapper objectMapper) {
        this.practiceSets = practiceSets;
        this.questions = questions;
        this.contentEvents = contentEvents;
        this.grammarEvents = grammarEvents;
        this.learningEvents = learningEvents;
        this.objectMapper = objectMapper;
        this.validator = new SourceIntegrityValidator(objectMapper);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public SealSource prepareSeal(UUID requestId, SealRequest request) {
        Objects.requireNonNull(requestId, "requestId must not be null");
        Objects.requireNonNull(request, "request must not be null");
        return switch (request) {
            case PracticeSetSeal setSeal -> preparePracticeSet(requestId, setSeal);
            case TopicSeal topicSeal -> prepareTopicSeal(requestId, topicSeal);
        };
    }

    @Override
    @Transactional(readOnly = true)
    public PracticeSetAvailabilityResponse getAvailability(UUID userId, UUID practiceSetId) {
        var set =
                practiceSets
                        .findVisibleById(practiceSetId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Practice set not found."));
        if (!"DYNAMIC".equals(set.getSelectionMode())
                || !allowsLearnerChoice(
                        set.getCategory(),
                        set.getDeckId(),
                        parseConfig(set.getSelectionConfig()))) {
            return new PracticeSetAvailabilityResponse(Status.NOT_SELECTABLE, 0);
        }
        if (!learningEvents.hasStudiedDeck(userId, set.getDeckId())) {
            return new PracticeSetAvailabilityResponse(Status.DECK_NOT_STUDIED, 0);
        }

        List<UUID> candidates = questions.findVocabularyCandidates(set.getDeckId(), List.of(NIL));
        int available =
                validVocabularySlots(practiceSetId, candidates, set.getQuestionCount()).size();
        return new PracticeSetAvailabilityResponse(
                available == 0 ? Status.NO_ELIGIBLE_QUESTIONS : Status.READY, available);
    }

    private record MistakePool(
            Map<UUID, com.masterenglish.api.common.events.PracticeEvents.MistakeAvailability>
                    availability,
            List<RawUnit> units,
            LoadedSources loaded,
            int count) {}

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, com.masterenglish.api.common.events.PracticeEvents.MistakeAvailability>
            assessMistakeSources(
                    List<com.masterenglish.api.common.events.PracticeEvents.MistakeQuestionRef>
                            refs) {
        return loadMistakePool(refs, false).availability();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public com.masterenglish.api.common.events.PracticeEvents.MistakeSealResult prepareMistakeSeal(
            UUID requestId, String category, List<UUID> ids) {
        Objects.requireNonNull(requestId);
        var pool =
                loadMistakePool(
                        ids.stream()
                                .map(
                                        q ->
                                                new com.masterenglish.api.common.events
                                                        .PracticeEvents.MistakeQuestionRef(
                                                        q, category))
                                .toList(),
                        true);
        List<UUID> invalid =
                pool.availability().entrySet().stream()
                        .filter(e -> !e.getValue().canPractice())
                        .map(Map.Entry::getKey)
                        .toList();
        if (!invalid.isEmpty() || pool.count() > 200)
            return new com.masterenglish.api.common.events.PracticeEvents.MistakeSealResult(
                    null, invalid, pool.count());
        SealSource source =
                assembleValidated(null, null, category, null, null, pool.units(), pool.count());
        return new com.masterenglish.api.common.events.PracticeEvents.MistakeSealResult(
                source, List.of(), pool.count());
    }

    private MistakePool loadMistakePool(
            List<com.masterenglish.api.common.events.PracticeEvents.MistakeQuestionRef> requested,
            boolean lock) {
        if (requested.size() > 100)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Too many mistake sources.");
        if (requested.isEmpty()) return new MistakePool(Map.of(), List.of(), null, 0);
        List<UUID> ids =
                requested.stream()
                        .map(
                                com.masterenglish.api.common.events.PracticeEvents
                                                .MistakeQuestionRef
                                        ::questionId)
                        .distinct()
                        .toList();
        var refs =
                questions.findMistakeSources(ids).stream()
                        .collect(
                                java.util.stream.Collectors.toMap(
                                        QuestionRepository.MistakeSourceRow::getQuestionId,
                                        Function.identity()));
        Set<UUID> groups = new HashSet<>(), standalone = new HashSet<>();
        for (UUID id : ids) {
            var ref = refs.get(id);
            if (ref == null) continue;
            if (ref.getGroupId() != null && ref.getInCurrentGroup()) groups.add(ref.getGroupId());
            else if (ref.getGroupId() == null) standalone.add(id);
        }
        int expanded =
                standalone.size()
                        + (int)
                                refs.values().stream()
                                        .filter(
                                                r ->
                                                        r.getGroupId() != null
                                                                && groups.contains(r.getGroupId())
                                                                && r.getInCurrentGroup())
                                        .count();
        if (lock && expanded > 200) return new MistakePool(Map.of(), List.of(), null, expanded);
        if (lock) {
            Set<UUID> visibleIds = new HashSet<>(refs.keySet());
            visibleIds.addAll(groups);
            if (!visibleIds.isEmpty()) questions.lockMistakeVisibleItems(visibleIds);
        }
        LoadedSources loaded = loadSources(groups, standalone, lock, true);
        Map<UUID, RawUnit> units = new HashMap<>();
        List<PlannedSlot> slots = new ArrayList<>();
        groups.forEach(id -> slots.add(new PlannedSlot(id, true, null)));
        standalone.forEach(id -> slots.add(new PlannedSlot(id, false, null)));
        slots.sort(Comparator.comparing(s -> s.unitId().toString()));
        slots.forEach(
                slot -> {
                    RawUnit unit = buildUnit(slot, loaded);
                    if (unit != null) units.put(slot.unitId(), unit);
                });
        var typeCodes =
                units.values().stream()
                        .flatMap(u -> u.questions().stream())
                        .map(RawQuestion::questionTypeCode)
                        .distinct()
                        .toList();
        Set<String> enabledTypes =
                typeCodes.isEmpty()
                        ? Set.of()
                        : new HashSet<>(
                                lock
                                        ? questions.lockEnabledMistakeTypes(typeCodes)
                                        : questions.findEnabledMistakeTypes(typeCodes));
        Map<UUID, com.masterenglish.api.common.events.PracticeEvents.MistakeAvailability>
                availability = new LinkedHashMap<>();
        for (var input : requested) {
            var ref = refs.get(input.questionId());
            RawUnit unit =
                    ref == null
                            ? null
                            : units.get(
                                    ref.getGroupId() == null
                                            ? input.questionId()
                                            : ref.getGroupId());
            boolean changed = ref != null && !input.category().equals(ref.getCategory());
            boolean valid =
                    !changed
                            && unit != null
                            && unit.questions().stream()
                                    .anyMatch(q -> q.questionId().equals(input.questionId()))
                            && unit.questions().stream()
                                    .allMatch(
                                            q ->
                                                    input.category().equals(q.category())
                                                            && refs.containsKey(q.questionId())
                                                            && enabledTypes.contains(
                                                                    q.questionTypeCode()))
                            && validator.validateUnit(unit, loaded.media()).isEmpty();
            availability.put(
                    input.questionId(),
                    new com.masterenglish.api.common.events.PracticeEvents.MistakeAvailability(
                            valid,
                            valid ? null : changed ? "CATEGORY_CHANGED" : "SOURCE_UNAVAILABLE"));
        }
        List<RawUnit> ordered =
                slots.stream().map(s -> units.get(s.unitId())).filter(Objects::nonNull).toList();
        return new MistakePool(
                Map.copyOf(availability),
                ordered,
                loaded,
                ordered.stream().mapToInt(u -> u.questions().size()).sum());
    }

    private SealSource preparePracticeSet(UUID requestId, PracticeSetSeal request) {
        UUID practiceSetId = request.practiceSetId();
        FixedSealVersionRow version =
                practiceSets
                        .findFixedSealVersion(practiceSetId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Practice set not found."));
        List<Integer> requestedParts = request.partNumbers();
        if (!requestedParts.isEmpty()
                && (!"TOEIC".equals(version.getCategory())
                        || !"FIXED".equals(version.getSelectionMode()))) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "partNumbers is only supported for FIXED TOEIC practice sets.");
        }
        if ("FIXED".equals(version.getSelectionMode())) {
            rejectCountOverride(request.questionCount());
            return prepareFixedSet(practiceSetId, version, requestedParts);
        }
        return prepareDynamicSet(requestId, toHeader(version), request);
    }

    private SealSource prepareFixedSet(
            UUID practiceSetId, FixedSealVersionRow version, List<Integer> requestedParts) {
        boolean fullSet = requestedParts.isEmpty();
        boolean cacheEligible = fullSet && version.getSlotCount() > 0 && version.getAllVisible();
        if (cacheEligible) {
            CachedFixedSeal cached = fixedSealCache.getIfPresent(practiceSetId);
            if (cached != null
                    && Objects.equals(cached.setRevisionId(), version.getSetRevisionId())
                    && cached.slotCount() == version.getSlotCount()
                    && Objects.equals(cached.childSignature(), version.getChildSignature())
                    && isMediaUnchanged(cached)) {
                return cached.sealSource();
            }
        }

        List<PlannedSlot> slots = new ArrayList<>();
        Set<UUID> groupIds = new LinkedHashSet<>();
        Set<UUID> questionIds = new LinkedHashSet<>();
        parseSlotSpecs(version.getSlotSpecs(), slots, groupIds, questionIds);

        LoadedSources loaded = loadSources(groupIds, questionIds, true);
        List<PlannedSlot> selectedSlots = slots;
        if (!fullSet) {
            Set<Integer> availableParts = new HashSet<>();
            for (PlannedSlot slot : slots) {
                Integer part = slotPartNumber(slot, loaded);
                if (part != null) {
                    availableParts.add(part);
                }
            }
            if (!availableParts.containsAll(requestedParts)) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Requested part is not in this practice set.");
            }
            Set<Integer> requestedSet = Set.copyOf(requestedParts);
            selectedSlots =
                    slots.stream()
                            .filter(slot -> requestedSet.contains(slotPartNumber(slot, loaded)))
                            .toList();
        }
        int requestedCount = countFixedRequested(selectedSlots, loaded);

        SealSource assembled =
                validateAndAssemble(
                        version.getSetId(),
                        version.getSetRevisionId(),
                        version.getCategory(),
                        version.getSetPartNumber(),
                        version.getTimeLimitSeconds(),
                        selectedSlots,
                        loaded,
                        requestedCount);
        if (cacheEligible) {
            fixedSealCache.put(
                    practiceSetId,
                    new CachedFixedSeal(
                            version.getSetRevisionId(),
                            version.getSlotCount(),
                            version.getChildSignature(),
                            Set.copyOf(loaded.mediaIds()),
                            Map.copyOf(loaded.media()),
                            assembled));
        }
        return assembled;
    }

    private static Integer slotPartNumber(PlannedSlot slot, LoadedSources loaded) {
        if (slot.grouped()) {
            SealGroupRow group = loaded.groupRows().get(slot.unitId());
            return group != null ? group.getPartNumber() : null;
        }
        SealQuestionRow question = loaded.standaloneQuestions().get(slot.unitId());
        return question != null ? question.getPartNumber() : null;
    }

    private boolean isMediaUnchanged(CachedFixedSeal cached) {
        if (cached.mediaIds().isEmpty()) {
            return true;
        }
        Map<UUID, MediaDescriptor> currentMedia = contentEvents.describeMedia(cached.mediaIds());
        return currentMedia.equals(cached.mediaDescriptors());
    }

    private static void parseSlotSpecs(
            String slotSpecs, List<PlannedSlot> slots, Set<UUID> groupIds, Set<UUID> questionIds) {
        if (slotSpecs == null || slotSpecs.isBlank()) {
            return;
        }
        int start = 0;
        int len = slotSpecs.length();
        while (start <= len) {
            int comma = slotSpecs.indexOf(',', start);
            String token =
                    comma < 0 ? slotSpecs.substring(start) : slotSpecs.substring(start, comma);
            int colon = token.indexOf(':');
            if (colon >= 0) {
                String gStr = token.substring(0, colon);
                String qStr = token.substring(colon + 1);
                if (!gStr.isEmpty()) {
                    UUID groupId = UUID.fromString(gStr);
                    groupIds.add(groupId);
                    slots.add(new PlannedSlot(groupId, true, null));
                } else if (!qStr.isEmpty()) {
                    UUID questionId = UUID.fromString(qStr);
                    questionIds.add(questionId);
                    slots.add(new PlannedSlot(questionId, false, null));
                }
            }
            if (comma < 0) {
                break;
            }
            start = comma + 1;
        }
    }

    private static SetHeader toHeader(FixedSealVersionRow row) {
        return new SetHeader(
                row.getSetId(),
                row.getSetRevisionId(),
                row.getCategory(),
                row.getSetPartNumber(),
                row.getSelectionConfig(),
                row.getTimeLimitSeconds(),
                row.getTopicId(),
                row.getDeckId());
    }

    private SealSource prepareDynamicSet(
            UUID requestId, SetHeader header, PracticeSetSeal request) {
        JsonNode config = parseConfig(header.selectionConfig());
        boolean selectable = allowsLearnerChoice(header.category(), header.deckId(), config);
        if (!selectable) {
            rejectCountOverride(request.questionCount());
        }
        int questionCount = config.path("questionCount").asInt(-1);
        if (questionCount < 1) {
            throw new IllegalStateException(
                    "Invalid dynamic selection_config questionCount for set " + header.setId());
        }
        if (selectable) {
            Integer chosen = request.questionCount();
            if (chosen != null) {
                if (chosen < 1 || chosen > questionCount) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR,
                            "questionCount must be between 1 and " + questionCount + ".");
                }
                questionCount = chosen;
            }
            if (request.learnerId() == null
                    || !learningEvents.hasStudiedDeck(request.learnerId(), header.deckId())) {
                throw new BusinessException(
                        ErrorCode.DECK_NOT_STUDIED,
                        "Review at least one meaning in this deck before starting the test.");
            }
        }

        return switch (header.category()) {
            case "TOEIC" -> prepareDynamicToeic(requestId, header, config, questionCount);
            case "VOCABULARY" -> prepareDynamicVocabulary(requestId, header, config, questionCount);
            case "GRAMMAR" -> prepareDynamicGrammar(requestId, header, config, questionCount);
            default ->
                    throw new IllegalStateException(
                            "Unsupported practice set category: " + header.category());
        };
    }

    private static boolean allowsLearnerChoice(String category, UUID deckId, JsonNode config) {
        return "VOCABULARY".equals(category)
                && deckId != null
                && config.path(PracticeSetSnapshotValidator.LEARNER_SELECTS_COUNT).booleanValue();
    }

    private static void rejectCountOverride(Integer count) {
        if (count != null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "This practice set does not allow choosing questionCount.");
        }
    }

    private SealSource prepareDynamicToeic(
            UUID requestId, SetHeader header, JsonNode config, int questionCount) {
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
                    header.setId());
            throw new IllegalStateException(
                    "Invalid dynamic selection_config partNumbers for set " + header.setId());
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

        List<RawUnit> validUnits =
                planWithBackfill(
                        header.setId(),
                        "TOEIC",
                        questionCount,
                        rejected ->
                                ToeicUnitPlanner.plan(
                                                requestId,
                                                questionCount,
                                                partNumbers,
                                                eligible.stream()
                                                        .filter(u -> !rejected.contains(u.unitId()))
                                                        .toList())
                                        .stream()
                                        .map(u -> new PlannedSlot(u.unitId(), u.grouped(), null))
                                        .toList());
        return assembleValidated(
                header.setId(),
                header.setRevisionId(),
                "TOEIC",
                header.setPartNumber(),
                header.timeLimitSeconds(),
                validUnits,
                questionCount);
    }

    private SealSource prepareDynamicVocabulary(
            UUID requestId, SetHeader header, JsonNode config, int questionCount) {
        UUID deckId = header.deckId();
        List<UUID> senseIds = readUuidList(config.path("wordSenseIds"));

        boolean hasDeck = deckId != null;
        boolean hasSenses = !senseIds.isEmpty();
        if (hasDeck == hasSenses) {
            log.error(
                    "Invalid VOCABULARY dynamic set configuration: practiceSetId={}",
                    header.setId());
            throw new IllegalStateException(
                    "DYNAMIC VOCABULARY set must specify exactly one of deck_id or wordSenseIds");
        }

        List<UUID> candidates =
                questions.findVocabularyCandidates(
                        hasDeck ? deckId : null, hasSenses ? senseIds : List.of(NIL));
        List<UUID> ordered =
                candidates.stream()
                        .distinct()
                        .sorted(
                                Comparator.comparing(
                                                (UUID id) ->
                                                        SelectionPlanner.orderKey(requestId, id))
                                        .thenComparing(UUID::toString))
                        .toList();

        List<PlannedSlot> selected = validVocabularySlots(header.setId(), ordered, questionCount);
        List<RawUnit> validUnits = lockSelectedUnits(header.setId(), "VOCABULARY", selected);
        return assembleValidated(
                header.setId(),
                header.setRevisionId(),
                "VOCABULARY",
                null,
                header.timeLimitSeconds(),
                validUnits,
                questionCount);
    }

    private List<PlannedSlot> validVocabularySlots(UUID setId, List<UUID> candidates, int limit) {
        // A vocabulary set uses standalone questions, so only validated slots count toward its
        // size.
        List<PlannedSlot> selected = new ArrayList<>();
        int batchSize = Math.max(limit, PracticeSetSnapshotValidator.MAX_LEARNER_QUESTION_COUNT);
        for (int start = 0; start < candidates.size(); start += batchSize) {
            List<UUID> batch =
                    candidates.subList(start, Math.min(start + batchSize, candidates.size()));
            LoadedSources sources = loadSources(Set.of(), batch, false);
            for (UUID questionId : batch) {
                PlannedSlot slot = new PlannedSlot(questionId, false, null);
                if (validUnit(setId, "VOCABULARY", slot, sources) != null) {
                    selected.add(slot);
                    if (selected.size() == limit) {
                        return selected;
                    }
                }
            }
        }
        return selected;
    }

    private SealSource prepareDynamicGrammar(
            UUID requestId, SetHeader header, JsonNode config, int questionCount) {
        UUID topicId = header.topicId();
        List<UUID> configTopics = readUuidList(config.path("grammarTopicIds"));

        boolean hasSingle = topicId != null;
        boolean hasMulti = !configTopics.isEmpty();
        if (hasSingle == hasMulti) {
            log.error(
                    "Invalid GRAMMAR dynamic set configuration: practiceSetId={}", header.setId());
            throw new IllegalStateException(
                    "DYNAMIC GRAMMAR set must specify exactly one of topic_id or grammarTopicIds");
        }

        List<UUID> topicIds = hasSingle ? List.of(topicId) : configTopics;
        return sealGrammarTopics(
                requestId,
                header.setId(),
                header.setRevisionId(),
                header.timeLimitSeconds(),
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

        List<RawUnit> validUnits =
                planWithBackfill(
                        practiceSetId,
                        "GRAMMAR",
                        questionCount,
                        rejected ->
                                SelectionPlanner.plan(
                                                requestId,
                                                topicIds,
                                                questionCount,
                                                candidates.stream()
                                                        .filter(
                                                                c ->
                                                                        !rejected.contains(
                                                                                c.questionId()))
                                                        .toList())
                                        .stream()
                                        .map(
                                                sel ->
                                                        new PlannedSlot(
                                                                sel.questionId(),
                                                                false,
                                                                sel.attributedTopicId()))
                                        .toList());
        return assembleValidated(
                practiceSetId,
                sourceRevisionId,
                "GRAMMAR",
                null,
                timeLimitSeconds,
                validUnits,
                questionCount);
    }

    /**
     * Plans, incrementally loads and validates a DYNAMIC selection. Units that fail the integrity
     * check are excluded and the plan is rebuilt, so the planner reports a shortage only when the
     * valid bank is short. Bounded by {@link #MAX_BACKFILL_ROUNDS}.
     */
    private List<RawUnit> planWithBackfill(
            UUID practiceSetId,
            String category,
            int requestedCount,
            Function<Set<UUID>, List<PlannedSlot>> planner) {
        Set<UUID> rejected = new HashSet<>();
        Set<UUID> loadedGroups = new HashSet<>();
        Set<UUID> loadedQuestions = new HashSet<>();
        Set<UUID> validatedUnits = new HashSet<>();
        LoadedSources cache = LoadedSources.empty();
        int lastValidQuestionCount = 0;
        List<PlannedSlot> convergedSlots = null;

        for (int round = 0; round < MAX_BACKFILL_ROUNDS; round++) {
            List<PlannedSlot> slots = planner.apply(rejected);
            Set<UUID> newGroupIds = new LinkedHashSet<>();
            Set<UUID> newQuestionIds = new LinkedHashSet<>();
            for (PlannedSlot slot : slots) {
                if (slot.grouped()) {
                    if (!loadedGroups.contains(slot.unitId())) {
                        newGroupIds.add(slot.unitId());
                    }
                } else if (!loadedQuestions.contains(slot.unitId())) {
                    newQuestionIds.add(slot.unitId());
                }
            }
            if (!newGroupIds.isEmpty() || !newQuestionIds.isEmpty()) {
                cache.merge(loadSources(newGroupIds, newQuestionIds, false));
                loadedGroups.addAll(newGroupIds);
                loadedQuestions.addAll(newQuestionIds);
            }

            int before = rejected.size();
            List<PlannedSlot> acceptedSlots = new ArrayList<>(slots.size());
            int validQuestions = 0;
            for (PlannedSlot slot : slots) {
                RawUnit unit;
                if (validatedUnits.contains(slot.unitId())) {
                    unit = buildUnit(slot, cache);
                    if (unit == null) {
                        rejected.add(slot.unitId());
                    }
                } else {
                    unit = validUnit(practiceSetId, category, slot, cache);
                    if (unit == null) {
                        rejected.add(slot.unitId());
                    } else {
                        validatedUnits.add(slot.unitId());
                    }
                }
                if (unit != null) {
                    acceptedSlots.add(slot);
                    validQuestions += unit.questions().size();
                }
            }
            lastValidQuestionCount = validQuestions;
            if (rejected.size() == before) {
                convergedSlots = acceptedSlots;
                break;
            }
        }

        if (convergedSlots == null) {
            log.error(
                    "Exceeded backfill round limit: practiceSetId={}, category={}, maxRounds={}, rejectedCount={}",
                    practiceSetId,
                    category,
                    MAX_BACKFILL_ROUNDS,
                    rejected.size());
            throw new BusinessException(
                    lastValidQuestionCount == 0
                            ? ErrorCode.NO_ELIGIBLE_QUESTIONS
                            : ErrorCode.INSUFFICIENT_QUESTIONS,
                    lastValidQuestionCount == 0
                            ? "No eligible questions."
                            : "Not enough eligible questions.",
                    Map.of(
                            "requestedCount",
                            requestedCount,
                            "availableCount",
                            lastValidQuestionCount));
        }

        return lockSelectedUnits(practiceSetId, category, convergedSlots);
    }

    private List<RawUnit> lockSelectedUnits(
            UUID practiceSetId, String category, List<PlannedSlot> slots) {
        if (slots.isEmpty()) {
            return List.of();
        }
        Set<UUID> finalGroupIds = new LinkedHashSet<>();
        Set<UUID> finalQuestionIds = new LinkedHashSet<>();
        for (PlannedSlot slot : slots) {
            if (slot.grouped()) {
                finalGroupIds.add(slot.unitId());
            } else {
                finalQuestionIds.add(slot.unitId());
            }
        }
        LoadedSources locked = loadSources(finalGroupIds, finalQuestionIds, true);
        List<RawUnit> lockedUnits = new ArrayList<>(slots.size());
        for (PlannedSlot slot : slots) {
            RawUnit unit = validUnit(practiceSetId, category, slot, locked);
            if (unit == null) {
                throw new StaleSealSelectionException(
                        "Selected question unit invalidated before canonical lock: "
                                + slot.unitId());
            }
            lockedUnits.add(unit);
        }
        return lockedUnits;
    }

    /** Returns the unit when it may be sealed into a set of this category, otherwise null. */
    private RawUnit validUnit(
            UUID practiceSetId, String category, PlannedSlot slot, LoadedSources loaded) {
        RawUnit unit = buildUnit(slot, loaded);
        if (unit == null) {
            log.error(
                    "Source unit missing or invisible: practiceSetId={}, unitId={}",
                    practiceSetId,
                    slot.unitId());
            return null;
        }
        List<String> violations = new ArrayList<>(validator.validateUnit(unit, loaded.media()));
        // A foreign-category question would break the TOEIC score columns at submit time.
        if (unit.questions().stream().anyMatch(q -> !category.equals(q.category()))) {
            violations.add("CATEGORY");
        }
        if (!violations.isEmpty()) {
            log.error(
                    "Source unit failed integrity check: practiceSetId={}, unitId={}, rules={}",
                    practiceSetId,
                    slot.unitId(),
                    violations);
            return null;
        }
        return unit;
    }

    private LoadedSources loadSources(
            Collection<UUID> groupIds, Collection<UUID> questionIds, boolean lock) {
        return loadSources(groupIds, questionIds, lock, false);
    }

    private LoadedSources loadSources(
            Collection<UUID> groupIds,
            Collection<UUID> questionIds,
            boolean lock,
            boolean currentGroupOnly) {
        // S2: ORDER BY g.id (FOR SHARE OF g when sealing the converged selection)
        Map<UUID, SealGroupRow> groupRows = new HashMap<>();
        if (!groupIds.isEmpty()) {
            List<SealGroupRow> rows =
                    lock
                            ? questions.findSealGroups(groupIds)
                            : questions.findCandidateSealGroups(groupIds);
            for (SealGroupRow g : rows) {
                groupRows.put(g.getGroupId(), g);
            }
        }

        // S3: ORDER BY q.id (FOR SHARE OF q when sealing the converged selection)
        Map<UUID, SealQuestionRow> standaloneQuestions = new HashMap<>();
        Map<UUID, List<SealQuestionRow>> groupQuestions = new HashMap<>();
        Set<UUID> allLoadedQuestionIds = new LinkedHashSet<>();

        if (!questionIds.isEmpty() || !groupIds.isEmpty()) {
            Collection<UUID> qParam = questionIds.isEmpty() ? List.of(NIL) : questionIds;
            Collection<UUID> gParam = groupIds.isEmpty() ? List.of(NIL) : groupIds;
            List<SealQuestionRow> rows =
                    lock
                            ? questions.findSealQuestions(qParam, gParam)
                            : questions.findCandidateSealQuestions(qParam, gParam);
            for (SealQuestionRow q : rows) {
                if (currentGroupOnly && q.getGroupId() != null && !q.getInCurrentGroup()) continue;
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
                mediaIds,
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
        for (PlannedSlot slot : slots) {
            RawUnit unit = validUnit(practiceSetId, category, slot, loaded);
            if (unit != null) {
                validUnits.add(unit);
            }
        }
        return assembleValidated(
                practiceSetId,
                sourceRevisionId,
                category,
                partNumber,
                timeLimitSeconds,
                validUnits,
                requestedCount);
    }

    private SealSource assembleValidated(
            UUID practiceSetId,
            UUID sourceRevisionId,
            String category,
            Integer partNumber,
            Integer timeLimitSeconds,
            List<RawUnit> validUnits,
            int requestedCount) {
        int validQuestionCount = validUnits.stream().mapToInt(u -> u.questions().size()).sum();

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
        if (json == null || json.isBlank() || "[]".equals(json)) {
            return List.of();
        }
        return refsCache.getOrCompute(json, this::readRefs);
    }

    private List<SealRef> readRefs(String json) {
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
            return List.copyOf(out);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed refs/evidence JSON", e);
        }
    }

    private List<RawOption> parseOptions(String json) {
        if (json == null || json.isBlank() || "[]".equals(json)) {
            return List.of();
        }
        return optionsCache.getOrCompute(json, this::readOptions);
    }

    private List<RawOption> readOptions(String json) {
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
            return List.copyOf(out);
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

    private record CachedFixedSeal(
            UUID setRevisionId,
            int slotCount,
            String childSignature,
            Set<UUID> mediaIds,
            Map<UUID, MediaDescriptor> mediaDescriptors,
            SealSource sealSource) {}

    private record SetHeader(
            UUID setId,
            UUID setRevisionId,
            String category,
            Integer setPartNumber,
            String selectionConfig,
            Integer timeLimitSeconds,
            UUID topicId,
            UUID deckId) {}

    private record PlannedSlot(UUID unitId, boolean grouped, UUID attributedTopicId) {}

    private record LoadedSources(
            Map<UUID, SealGroupRow> groupRows,
            Map<UUID, SealQuestionRow> standaloneQuestions,
            Map<UUID, List<SealQuestionRow>> groupQuestions,
            Map<UUID, List<RawMaterial>> groupMaterials,
            Map<UUID, List<RawMaterial>> questionMaterials,
            Set<UUID> mediaIds,
            Map<UUID, MediaDescriptor> media) {

        static LoadedSources empty() {
            return new LoadedSources(
                    new HashMap<>(),
                    new HashMap<>(),
                    new HashMap<>(),
                    new HashMap<>(),
                    new HashMap<>(),
                    new LinkedHashSet<>(),
                    new HashMap<>());
        }

        void merge(LoadedSources other) {
            groupRows.putAll(other.groupRows);
            standaloneQuestions.putAll(other.standaloneQuestions);
            groupQuestions.putAll(other.groupQuestions);
            groupMaterials.putAll(other.groupMaterials);
            questionMaterials.putAll(other.questionMaterials);
            mediaIds.addAll(other.mediaIds);
            media.putAll(other.media);
        }
    }
}
