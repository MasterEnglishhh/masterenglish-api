package com.masterenglish.api.common.events;

import com.masterenglish.api.common.api.WordSenseCardDto;
import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class VocabularyEvents {
    private final ModuleEvents events;

    VocabularyEvents(ModuleEvents events) {
        this.events = events;
    }

    public List<WordSenseCardDto> getDeckCards(UUID deckId) {
        return events.request(reply -> new DeckCardsRequested(deckId, reply));
    }

    public Optional<WordSenseCardDto> getCardBySenseId(UUID senseId) {
        return events.request(reply -> new SenseCardRequested(senseId, reply));
    }

    public Map<UUID, WordSenseCardDto> getCardsBySenseIds(Set<UUID> senseIds) {
        if (senseIds == null || senseIds.isEmpty()) {
            return Map.of();
        }
        return events.request(reply -> new SenseCardsByIdsRequested(Set.copyOf(senseIds), reply));
    }

    public void requireWord(UUID wordId) {
        events.<Void>request(reply -> new WordAccessRequested(wordId, reply));
    }

    public void verifyReviewCard(
            UUID senseId, UUID wordId, UUID revisionId, UUID deckId, UUID deckRevisionId) {
        events.<Void>request(
                reply ->
                        new ReviewCardValidationRequested(
                                senseId, wordId, revisionId, deckId, deckRevisionId, reply));
    }

    public List<DeckSummaryView> findActiveDecksByIds(Set<UUID> deckIds) {
        return events.request(reply -> new ActiveDecksByIdsRequested(Set.copyOf(deckIds), reply));
    }

    public List<Resource> findAiTutorDecks(List<UUID> senseIds) {
        return events.request(reply -> new AiTutorDecksRequested(List.copyOf(senseIds), reply));
    }

    /** Nghĩa của các từ đã xuất bản khớp {@code query}, lấy tối đa {@code wordLimit} từ. */
    public List<SenseOption> searchPublishedSenses(String query, int wordLimit) {
        return events.request(reply -> new PublishedSensesSearchRequested(query, wordLimit, reply));
    }

    public Map<UUID, WordSummaryView> findWordSummaries(Set<UUID> wordIds) {
        if (wordIds == null || wordIds.isEmpty()) {
            return Map.of();
        }
        return events.request(reply -> new WordSummariesRequested(Set.copyOf(wordIds), reply));
    }

    public Set<UUID> searchWordIdsByLemma(String query) {
        if (query == null || query.isBlank()) {
            return Set.of();
        }
        return events.request(reply -> new WordIdsSearchRequested(query.trim(), reply));
    }

    public record WordSummaryView(UUID id, String lemma, String ipa, String audioUrl) {}

    public record WordSummariesRequested(
            Set<UUID> wordIds, EventReply<Map<UUID, WordSummaryView>> reply) {}

    public record WordIdsSearchRequested(String query, EventReply<Set<UUID>> reply) {}

    public record SenseOption(
            UUID senseId, String lemma, String partOfSpeech, String cefrLevel, String meaningVi) {}

    public record PublishedSensesSearchRequested(
            String query, int wordLimit, EventReply<List<SenseOption>> reply) {}

    public record DeckSummaryView(UUID id, String title, String level) {}

    public record ActiveDecksByIdsRequested(
            Set<UUID> deckIds, EventReply<List<DeckSummaryView>> reply) {}

    public record AiTutorDecksRequested(List<UUID> senseIds, EventReply<List<Resource>> reply) {}

    public record DeckCardsRequested(UUID deckId, EventReply<List<WordSenseCardDto>> reply) {}

    public record SenseCardRequested(UUID senseId, EventReply<Optional<WordSenseCardDto>> reply) {}

    public record SenseCardsByIdsRequested(
            Set<UUID> senseIds, EventReply<Map<UUID, WordSenseCardDto>> reply) {}

    public record WordAccessRequested(UUID wordId, EventReply<Void> reply) {}

    public record ReviewCardValidationRequested(
            UUID senseId,
            UUID wordId,
            UUID revisionId,
            UUID deckId,
            UUID deckRevisionId,
            EventReply<Void> reply) {}
}
