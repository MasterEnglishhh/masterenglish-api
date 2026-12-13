package com.masterenglish.api.modules.vocabulary.service.impl;

import com.masterenglish.api.common.events.VocabularyEvents.ActiveDecksByIdsRequested;
import com.masterenglish.api.common.events.VocabularyEvents.AiTutorDecksRequested;
import com.masterenglish.api.common.events.VocabularyEvents.DeckCardsRequested;
import com.masterenglish.api.common.events.VocabularyEvents.PublishedSensesSearchRequested;
import com.masterenglish.api.common.events.VocabularyEvents.ReviewCardValidationRequested;
import com.masterenglish.api.common.events.VocabularyEvents.SenseCardRequested;
import com.masterenglish.api.common.events.VocabularyEvents.SenseCardsByIdsRequested;
import com.masterenglish.api.common.events.VocabularyEvents.SenseOption;
import com.masterenglish.api.common.events.VocabularyEvents.WordAccessRequested;
import com.masterenglish.api.common.events.VocabularyEvents.WordIdsSearchRequested;
import com.masterenglish.api.common.events.VocabularyEvents.WordSummariesRequested;
import com.masterenglish.api.modules.vocabulary.service.VocabularyQueryService;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

@Component
class VocabularyEventHandler {
    private final VocabularyQueryService vocabulary;

    VocabularyEventHandler(VocabularyQueryService vocabulary) {
        this.vocabulary = vocabulary;
    }

    @EventListener
    void on(PublishedSensesSearchRequested event) {
        var words =
                vocabulary.getWords(
                        event.query(),
                        null,
                        null,
                        PageRequest.of(0, event.wordLimit(), Sort.by("lemma")));
        event.reply()
                .complete(
                        words.items().stream()
                                .flatMap(
                                        word ->
                                                word.senses().stream()
                                                        .map(
                                                                sense ->
                                                                        new SenseOption(
                                                                                sense.id(),
                                                                                word.lemma(),
                                                                                sense
                                                                                        .partOfSpeech(),
                                                                                sense.cefrLevel(),
                                                                                sense.meaningVi())))
                                .toList());
    }

    @EventListener
    void on(DeckCardsRequested event) {
        event.reply().complete(vocabulary.getDeckCards(event.deckId()));
    }

    @EventListener
    void on(SenseCardRequested event) {
        event.reply().complete(vocabulary.getCardBySenseId(event.senseId()));
    }

    @EventListener
    void on(SenseCardsByIdsRequested event) {
        event.reply().complete(vocabulary.getCardsBySenseIds(event.senseIds()));
    }

    @EventListener
    void on(WordAccessRequested event) {
        vocabulary.getWordDetail(event.wordId());
        event.reply().complete(null);
    }

    @EventListener
    void on(ReviewCardValidationRequested event) {
        vocabulary.resolveReviewCard(
                event.senseId(),
                event.wordId(),
                event.revisionId(),
                event.deckId(),
                event.deckRevisionId());
        event.reply().complete(null);
    }

    @EventListener
    void on(ActiveDecksByIdsRequested event) {
        event.reply().complete(vocabulary.findActiveDecksByIds(event.deckIds()));
    }

    @EventListener
    void on(AiTutorDecksRequested event) {
        event.reply().complete(vocabulary.findAiTutorDecks(event.senseIds()));
    }

    @EventListener
    void on(WordSummariesRequested event) {
        event.reply().complete(vocabulary.findWordSummaries(event.wordIds()));
    }

    @EventListener
    void on(WordIdsSearchRequested event) {
        event.reply().complete(vocabulary.searchWordIdsByLemma(event.query()));
    }
}
