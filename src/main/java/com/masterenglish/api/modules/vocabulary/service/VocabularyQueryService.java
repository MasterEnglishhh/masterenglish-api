package com.masterenglish.api.modules.vocabulary.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.api.WordSenseCardDto;
import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import com.masterenglish.api.common.events.VocabularyEvents.DeckSummaryView;
import com.masterenglish.api.common.events.VocabularyEvents.WordSummaryView;
import com.masterenglish.api.modules.vocabulary.dto.response.DeckDetailDto;
import com.masterenglish.api.modules.vocabulary.dto.response.DeckDto;
import com.masterenglish.api.modules.vocabulary.dto.response.WordDetailDto;
import com.masterenglish.api.modules.vocabulary.dto.response.WordListDto;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface VocabularyQueryService {

    PageResponse<WordListDto> getWords(
            String q, String cefrLevel, String partOfSpeech, Pageable pageable);

    WordDetailDto getWordDetail(UUID wordId);

    PageResponse<DeckDto> getDecks(String q, String level, Pageable pageable);

    DeckDetailDto getDeckDetail(UUID deckId);

    List<WordSenseCardDto> getDeckCards(UUID deckId);

    Optional<WordSenseCardDto> getCardBySenseId(UUID wordSenseId);

    Map<UUID, WordSenseCardDto> getCardsBySenseIds(Set<UUID> wordSenseIds);

    WordSenseCardDto resolveReviewCard(
            UUID senseId, UUID wordId, UUID revisionId, UUID deckId, UUID deckRevisionId);

    List<DeckSummaryView> findActiveDecksByIds(Set<UUID> deckIds);

    List<Resource> findAiTutorDecks(List<UUID> senseIds);

    Map<UUID, WordSummaryView> findWordSummaries(Set<UUID> wordIds);

    Set<UUID> searchWordIdsByLemma(String query);
}
