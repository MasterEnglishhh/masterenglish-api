package com.masterenglish.api.modules.vocabulary.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.api.SearchPatterns;
import com.masterenglish.api.common.api.WordSenseCardDto;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.SenseAudioTarget;
import com.masterenglish.api.common.events.VocabularyEvents.DeckSummaryView;
import com.masterenglish.api.common.events.VocabularyEvents.WordSummaryView;
import com.masterenglish.api.modules.vocabulary.dto.response.DeckDetailDto;
import com.masterenglish.api.modules.vocabulary.dto.response.DeckDto;
import com.masterenglish.api.modules.vocabulary.dto.response.WordDetailDto;
import com.masterenglish.api.modules.vocabulary.dto.response.WordListDto;
import com.masterenglish.api.modules.vocabulary.entity.Deck;
import com.masterenglish.api.modules.vocabulary.entity.Word;
import com.masterenglish.api.modules.vocabulary.entity.WordSense;
import com.masterenglish.api.modules.vocabulary.entity.WordSenseExample;
import com.masterenglish.api.modules.vocabulary.repository.DeckRepository;
import com.masterenglish.api.modules.vocabulary.repository.DeckWordRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseExampleRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseRepository;
import com.masterenglish.api.modules.vocabulary.service.VocabularyQueryService;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class VocabularyQueryServiceImpl implements VocabularyQueryService {

    private final WordRepository wordRepository;
    private final WordSenseRepository senseRepository;
    private final WordSenseExampleRepository exampleRepository;
    private final DeckRepository deckRepository;
    private final DeckWordRepository deckWordRepository;
    private final ContentEvents content;
    private final ObjectMapper objectMapper;

    public VocabularyQueryServiceImpl(
            WordRepository wordRepository,
            WordSenseRepository senseRepository,
            WordSenseExampleRepository exampleRepository,
            DeckRepository deckRepository,
            DeckWordRepository deckWordRepository,
            ContentEvents content,
            ObjectMapper objectMapper) {
        this.wordRepository = wordRepository;
        this.senseRepository = senseRepository;
        this.exampleRepository = exampleRepository;
        this.deckRepository = deckRepository;
        this.deckWordRepository = deckWordRepository;
        this.content = content;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<WordListDto> getWords(
            String q, String cefrLevel, String partOfSpeech, Pageable pageable) {
        String cleanQ = q != null && !q.isBlank() ? q.trim() : null;
        String cleanCefr = cefrLevel != null && !cefrLevel.isBlank() ? cefrLevel.trim() : null;
        String cleanPos =
                partOfSpeech != null && !partOfSpeech.isBlank() ? partOfSpeech.trim() : null;

        Page<Word> page =
                wordRepository.searchWords(
                        SearchPatterns.lowerPrefixPattern(cleanQ), cleanCefr, cleanPos, pageable);

        List<UUID> wordIds = page.getContent().stream().map(Word::getId).toList();
        Map<UUID, List<WordSense>> sensesByWord = new HashMap<>();
        Map<UUID, UUID> wordRevisions = new LinkedHashMap<>();
        if (!wordIds.isEmpty()) {
            for (WordSense s :
                    senseRepository.findByWordIdInAndArchivedFalseOrderByWordIdAscSenseNoAsc(
                            wordIds)) {
                sensesByWord.computeIfAbsent(s.getWordId(), ignored -> new ArrayList<>()).add(s);
            }
            for (Word word : page.getContent()) {
                if (word.getPublishedRevisionId() != null) {
                    wordRevisions.put(word.getId(), word.getPublishedRevisionId());
                }
            }
        }
        Map<UUID, String> audioByWord =
                wordRevisions.isEmpty() ? Map.of() : content.audioUrls(wordRevisions);

        return PageResponse.from(
                page,
                word -> {
                    List<WordSense> senses = sensesByWord.getOrDefault(word.getId(), List.of());
                    List<WordListDto.SenseSummaryDto> senseSummaries =
                            senses.stream()
                                    .filter(
                                            s ->
                                                    (cleanCefr == null
                                                                    || cleanCefr.equalsIgnoreCase(
                                                                            s.getCefrLevel()))
                                                            && (cleanPos == null
                                                                    || cleanPos.equalsIgnoreCase(
                                                                            s.getPartOfSpeech())))
                                    .map(
                                            s ->
                                                    new WordListDto.SenseSummaryDto(
                                                            s.getId(),
                                                            s.getSenseNo(),
                                                            s.getPartOfSpeech(),
                                                            s.getCefrLevel(),
                                                            s.getMeaningVi(),
                                                            s.getDefinitionEn()))
                                    .toList();

                    return new WordListDto(
                            word.getId(),
                            word.getLemma(),
                            word.getLanguageCode(),
                            word.getIpa(),
                            audioByWord.get(word.getId()),
                            senseSummaries);
                });
    }

    @Override
    @Transactional(readOnly = true)
    public WordDetailDto getWordDetail(UUID wordId) {
        log.debug("Reading vocabulary detail for word {}", wordId);
        Word word =
                wordRepository
                        .findActiveById(wordId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Word not found: " + wordId));

        List<WordSense> senses =
                senseRepository.findByWordIdAndArchivedFalseOrderBySenseNoAsc(word.getId());
        List<UUID> senseIds = senses.stream().map(WordSense::getId).toList();
        Map<UUID, List<WordSenseExample>> examplesBySense = new HashMap<>();
        if (!senseIds.isEmpty()) {
            for (WordSenseExample ex :
                    exampleRepository.findByWordSenseIdInOrderByWordSenseIdAscPositionAsc(
                            senseIds)) {
                examplesBySense
                        .computeIfAbsent(ex.getWordSenseId(), ignored -> new ArrayList<>())
                        .add(ex);
            }
        }
        List<WordDetailDto.SenseDetailDto> senseDetails =
                senses.stream()
                        .map(
                                s -> {
                                    List<WordSenseExample> examples =
                                            examplesBySense.getOrDefault(s.getId(), List.of());
                                    List<WordDetailDto.ExampleDto> exampleDtos =
                                            examples.stream()
                                                    .map(
                                                            e ->
                                                                    new WordDetailDto.ExampleDto(
                                                                            e.getId(),
                                                                            e.getPosition(),
                                                                            e.getExampleEn(),
                                                                            e.getExampleVi()))
                                                    .toList();

                                    return new WordDetailDto.SenseDetailDto(
                                            s.getId(),
                                            s.getSenseNo(),
                                            s.getPartOfSpeech(),
                                            s.getCefrLevel(),
                                            s.getMeaningVi(),
                                            s.getDefinitionEn(),
                                            exampleDtos);
                                })
                        .toList();

        return new WordDetailDto(
                word.getId(),
                word.getLemma(),
                word.getLanguageCode(),
                word.getIpa(),
                content.audioUrl(word.getId(), word.getPublishedRevisionId()),
                senseDetails);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DeckDto> getDecks(String q, String level, Pageable pageable) {
        String cleanQ = q != null && !q.isBlank() ? q.trim() : null;
        String cleanLevel = level != null && !level.isBlank() ? level.trim() : null;
        String qPattern = SearchPatterns.lowerContainsPattern(cleanQ);

        Page<Deck> page;
        if (qPattern != null && cleanLevel != null) {
            page = deckRepository.searchByTitleAndLevel(qPattern, cleanLevel, pageable);
        } else if (qPattern != null) {
            page = deckRepository.searchByTitle(qPattern, pageable);
        } else if (cleanLevel != null) {
            page = deckRepository.searchByLevel(cleanLevel, pageable);
        } else {
            page = deckRepository.findAllActive(pageable);
        }

        List<UUID> deckIds = page.getContent().stream().map(Deck::getId).toList();
        Map<UUID, Long> cardCounts = new HashMap<>();
        if (!deckIds.isEmpty()) {
            for (Object[] row : deckWordRepository.countByDeckIds(deckIds)) {
                cardCounts.put((UUID) row[0], ((Number) row[1]).longValue());
            }
        }

        return PageResponse.from(
                page,
                deck ->
                        new DeckDto(
                                deck.getId(),
                                deck.getTitle(),
                                deck.getDescription(),
                                deck.getLevel(),
                                cardCounts.getOrDefault(deck.getId(), 0L),
                                deck.getCreatedAt()));
    }

    @Override
    @Transactional(readOnly = true)
    public DeckDetailDto getDeckDetail(UUID deckId) {
        Deck deck =
                deckRepository
                        .findActiveById(deckId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Deck not found: " + deckId));

        long cardCount = deckWordRepository.countByIdDeckId(deck.getId());
        return new DeckDetailDto(
                deck.getId(),
                deck.getTitle(),
                deck.getDescription(),
                deck.getLevel(),
                cardCount,
                deck.getPublishedRevisionId(),
                deck.getCreatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public List<WordSenseCardDto> getDeckCards(UUID deckId) {
        Deck deck =
                deckRepository
                        .findActiveById(deckId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "Deck not found."));
        return snapshotCards(deckId, deck.getPublishedRevisionId(), false);
    }

    private List<WordSenseCardDto> snapshotCards(UUID deckId, UUID revisionId, boolean lock) {
        String snapshot =
                content.snapshot(deckId, revisionId, "DECK", lock)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Deck revision unavailable."));
        var root = data(snapshot);
        List<DeckMemberRef> members = new ArrayList<>();
        Set<UUID> senseIds = new HashSet<>();
        for (var member : root.path("members")) {
            UUID senseId = uuid(member, "word_sense_id");
            UUID wordId = uuid(member, "word_id");
            UUID wordRevisionId = uuid(member, "pinned_word_revision_id");
            members.add(
                    new DeckMemberRef(
                            member.path("position").asInt(), senseId, wordId, wordRevisionId));
            senseIds.add(senseId);
        }
        if (members.isEmpty()) {
            return List.of();
        }
        if (lock) {
            List<WordSenseCardDto> cards = new ArrayList<>();
            for (DeckMemberRef member : members) {
                cardFromSnapshot(
                                deckId,
                                revisionId,
                                member.position(),
                                member.senseId(),
                                member.wordId(),
                                member.wordRevisionId(),
                                true)
                        .ifPresent(cards::add);
            }
            cards.sort(
                    Comparator.comparingInt(WordSenseCardDto::position)
                            .thenComparing(WordSenseCardDto::wordSenseId));
            return cards;
        }

        Map<UUID, UUID> activeSenseOwners = new HashMap<>();
        for (WordSense s : senseRepository.findByIdInAndArchivedFalse(senseIds)) {
            activeSenseOwners.put(s.getId(), s.getWordId());
        }
        Map<UUID, UUID> revisionItems = new LinkedHashMap<>();
        List<SenseAudioTarget> audioTargets = new ArrayList<>();
        for (DeckMemberRef member : members) {
            if (member.wordId().equals(activeSenseOwners.get(member.senseId()))) {
                revisionItems.put(member.wordRevisionId(), member.wordId());
                audioTargets.add(
                        new SenseAudioTarget(
                                member.wordId(), member.wordRevisionId(), member.senseId()));
            }
        }
        if (revisionItems.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> wordSnapshots = content.snapshotsByRevision(revisionItems, "WORD");
        Map<UUID, String> audioUrls = content.senseAudioUrls(audioTargets);
        Map<UUID, JsonNode> parsedRoots = new HashMap<>();

        List<WordSenseCardDto> cards = new ArrayList<>();
        for (DeckMemberRef member : members) {
            if (!member.wordId().equals(activeSenseOwners.get(member.senseId()))) {
                continue;
            }
            String wordSnapshot = wordSnapshots.get(member.wordRevisionId());
            if (wordSnapshot == null) {
                continue;
            }
            JsonNode wordRoot =
                    parsedRoots.computeIfAbsent(member.wordRevisionId(), key -> data(wordSnapshot));
            buildCardFromRoot(
                            deckId,
                            revisionId,
                            member.position(),
                            member.senseId(),
                            member.wordId(),
                            member.wordRevisionId(),
                            wordRoot,
                            audioUrls.get(member.senseId()))
                    .ifPresent(cards::add);
        }
        cards.sort(
                Comparator.comparingInt(WordSenseCardDto::position)
                        .thenComparing(WordSenseCardDto::wordSenseId));
        return cards;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WordSenseCardDto> getCardBySenseId(UUID senseId) {
        return senseRepository
                .findByIdAndArchivedFalse(senseId)
                .flatMap(
                        sense ->
                                wordRepository
                                        .findActiveById(sense.getWordId())
                                        .flatMap(
                                                word ->
                                                        cardFromSnapshot(
                                                                null,
                                                                null,
                                                                0,
                                                                senseId,
                                                                word.getId(),
                                                                word.getPublishedRevisionId(),
                                                                false)));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, WordSenseCardDto> getCardsBySenseIds(Set<UUID> senseIds) {
        if (senseIds == null || senseIds.isEmpty()) {
            return Map.of();
        }
        List<WordSense> activeSenses = senseRepository.findByIdInAndArchivedFalse(senseIds);
        if (activeSenses.isEmpty()) {
            return Map.of();
        }
        Set<UUID> wordIds =
                activeSenses.stream().map(WordSense::getWordId).collect(Collectors.toSet());
        Map<UUID, Word> activeWords =
                wordRepository.findAllActiveByIds(wordIds).stream()
                        .collect(Collectors.toMap(Word::getId, w -> w));
        if (activeWords.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UUID> revisionItems = new LinkedHashMap<>();
        List<SenseAudioTarget> audioTargets = new ArrayList<>();
        for (WordSense sense : activeSenses) {
            Word word = activeWords.get(sense.getWordId());
            if (word != null && word.getPublishedRevisionId() != null) {
                revisionItems.put(word.getPublishedRevisionId(), word.getId());
                audioTargets.add(
                        new SenseAudioTarget(
                                word.getId(), word.getPublishedRevisionId(), sense.getId()));
            }
        }
        if (revisionItems.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> wordSnapshots = content.snapshotsByRevision(revisionItems, "WORD");
        Map<UUID, String> audioUrls = content.senseAudioUrls(audioTargets);
        Map<UUID, JsonNode> parsedRoots = new HashMap<>();

        Map<UUID, WordSenseCardDto> cards = new LinkedHashMap<>();
        for (WordSense sense : activeSenses) {
            Word word = activeWords.get(sense.getWordId());
            if (word == null || word.getPublishedRevisionId() == null) {
                continue;
            }
            UUID revisionId = word.getPublishedRevisionId();
            String wordSnapshot = wordSnapshots.get(revisionId);
            if (wordSnapshot == null) {
                continue;
            }
            JsonNode wordRoot = parsedRoots.computeIfAbsent(revisionId, key -> data(wordSnapshot));
            buildCardFromRoot(
                            null,
                            null,
                            0,
                            sense.getId(),
                            word.getId(),
                            revisionId,
                            wordRoot,
                            audioUrls.get(sense.getId()))
                    .ifPresent(card -> cards.put(sense.getId(), card));
        }
        return Collections.unmodifiableMap(cards);
    }

    @Override
    @Transactional
    public WordSenseCardDto resolveReviewCard(
            UUID senseId, UUID wordId, UUID revisionId, UUID deckId, UUID deckRevisionId) {
        if ((deckId == null) != (deckRevisionId == null)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Deck and deck revision must be provided together.");
        }
        Optional<WordSenseCardDto> card = Optional.empty();
        if (deckId != null) {
            // Lock only the DECK revision and the single requested WORD revision instead of
            // locking every word inside the deck on each card review.
            String deckSnapshot =
                    content.snapshot(deckId, deckRevisionId, "DECK", true)
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    ErrorCode.RESOURCE_NOT_FOUND,
                                                    "Deck revision unavailable."));
            var root = data(deckSnapshot);
            Integer matchedPosition = null;
            for (var member : root.path("members")) {
                if (senseId.equals(uuid(member, "word_sense_id"))
                        && wordId.equals(uuid(member, "word_id"))
                        && revisionId.equals(uuid(member, "pinned_word_revision_id"))) {
                    matchedPosition = member.path("position").asInt();
                    break;
                }
            }
            if (matchedPosition != null) {
                card =
                        cardFromSnapshot(
                                deckId,
                                deckRevisionId,
                                matchedPosition,
                                senseId,
                                wordId,
                                revisionId,
                                true);
            }
        } else {
            card = cardFromSnapshot(null, null, 0, senseId, wordId, revisionId, true);
        }
        return card.orElseThrow(
                () ->
                        new BusinessException(
                                ErrorCode.CONFLICT,
                                "Card context is no longer available. Reload the queue."));
    }

    @Override
    @Transactional(readOnly = true)
    public List<DeckSummaryView> findActiveDecksByIds(Set<UUID> deckIds) {
        if (deckIds == null || deckIds.isEmpty()) {
            return List.of();
        }
        return deckRepository.findAllActiveByIds(deckIds).stream()
                .map(d -> new DeckSummaryView(d.getId(), d.getTitle(), d.getLevel()))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<Resource> findAiTutorDecks(List<UUID> senseIds) {
        if (senseIds == null || senseIds.isEmpty()) {
            return List.of();
        }
        return deckRepository
                .findActiveByWordSenseIds(senseIds.stream().distinct().toList())
                .stream()
                .map(deck -> new Resource(deck.getId(), deck.getTitle()))
                .toList();
    }

    private Optional<WordSenseCardDto> cardFromSnapshot(
            UUID deckId,
            UUID deckRevisionId,
            int position,
            UUID senseId,
            UUID wordId,
            UUID revisionId,
            boolean lock) {
        if (senseRepository
                .findByIdAndArchivedFalse(senseId)
                .filter(s -> s.getWordId().equals(wordId))
                .isEmpty()) return Optional.empty();
        return content.snapshot(wordId, revisionId, "WORD", lock)
                .flatMap(
                        snapshot ->
                                buildCardFromRoot(
                                        deckId,
                                        deckRevisionId,
                                        position,
                                        senseId,
                                        wordId,
                                        revisionId,
                                        data(snapshot),
                                        content.audioUrl(wordId, revisionId, senseId)));
    }

    private Optional<WordSenseCardDto> buildCardFromRoot(
            UUID deckId,
            UUID deckRevisionId,
            int position,
            UUID senseId,
            UUID wordId,
            UUID revisionId,
            JsonNode root,
            String audioUrl) {
        for (var sense : root.path("senses")) {
            if (!sense.path("id").asText().equals(senseId.toString())) continue;
            List<WordSenseCardDto.ExampleDto> examples = new ArrayList<>();
            for (var example : sense.path("examples")) {
                examples.add(
                        new WordSenseCardDto.ExampleDto(
                                uuid(example, "id"),
                                (short) example.path("position").asInt(),
                                example.path("example_en").asText(),
                                text(example, "example_vi")));
            }
            examples.sort(Comparator.comparingInt(WordSenseCardDto.ExampleDto::position));
            return Optional.of(
                    new WordSenseCardDto(
                            deckId,
                            deckRevisionId,
                            position,
                            senseId,
                            wordId,
                            revisionId,
                            root.path("lemma").asText(),
                            text(root, "ipa"),
                            sense.path("part_of_speech").asText(),
                            sense.path("cefr_level").asText(),
                            sense.path("meaning_vi").asText(),
                            text(sense, "definition_en"),
                            examples,
                            audioUrl,
                            false,
                            null));
        }
        return Optional.empty();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, WordSummaryView> findWordSummaries(Set<UUID> wordIds) {
        if (wordIds == null || wordIds.isEmpty()) {
            return Map.of();
        }
        List<Word> words = wordRepository.findAllById(wordIds);
        Map<UUID, UUID> wordRevisions = new LinkedHashMap<>();
        for (Word word : words) {
            if (word.getPublishedRevisionId() != null) {
                wordRevisions.put(word.getId(), word.getPublishedRevisionId());
            }
        }
        Map<UUID, String> audioByWord =
                wordRevisions.isEmpty() ? Map.of() : content.audioUrls(wordRevisions);
        Map<UUID, WordSummaryView> result = new LinkedHashMap<>();
        for (Word word : words) {
            result.put(
                    word.getId(),
                    new WordSummaryView(
                            word.getId(),
                            word.getLemma(),
                            word.getIpa(),
                            audioByWord.get(word.getId())));
        }
        return Collections.unmodifiableMap(result);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> searchWordIdsByLemma(String query) {
        if (query == null || query.isBlank()) {
            return Set.of();
        }
        String pattern = SearchPatterns.lowerPrefixPattern(query.trim());
        return wordRepository
                .searchByLemmaPrefix(
                        pattern, org.springframework.data.domain.PageRequest.of(0, 200))
                .getContent()
                .stream()
                .map(Word::getId)
                .collect(Collectors.toUnmodifiableSet());
    }

    private record DeckMemberRef(int position, UUID senseId, UUID wordId, UUID wordRevisionId) {}

    private JsonNode data(String snapshot) {
        try {
            var root = objectMapper.readTree(snapshot);
            return root.has("data") ? root.path("data") : root;
        } catch (Exception ex) {
            throw new BusinessException(ErrorCode.CONFLICT, "Published content is unreadable.");
        }
    }

    private UUID uuid(JsonNode node, String name) {
        return UUID.fromString(node.path(name).asText());
    }

    private String text(JsonNode node, String name) {
        return node.path(name).isMissingNode() || node.path(name).isNull()
                ? null
                : node.path(name).asText();
    }
}
