package com.masterenglish.api.modules.vocabulary.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.modules.vocabulary.dto.request.CompleteTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.request.StartTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingCompleteResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingSummaryResponse;
import com.masterenglish.api.modules.vocabulary.entity.Deck;
import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import com.masterenglish.api.modules.vocabulary.repository.DeckRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionItemRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TypingSessionServiceTests {

    private static final Instant NOW = Instant.parse("2026-12-06T03:00:00Z");

    private TypingSessionRepository sessionRepository;
    private TypingSessionItemRepository itemRepository;
    private DeckRepository deckRepository;
    private WordSenseRepository wordSenseRepository;
    private TypingSessionServiceImpl service;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(TypingSessionRepository.class);
        itemRepository = mock(TypingSessionItemRepository.class);
        deckRepository = mock(DeckRepository.class);
        wordSenseRepository = mock(WordSenseRepository.class);
        when(wordSenseRepository.countByIdIn(any()))
                .thenAnswer(
                        inv -> {
                            Collection<?> ids = inv.getArgument(0);
                            return ids == null ? 0L : (long) ids.size();
                        });
        service =
                new TypingSessionServiceImpl(
                        sessionRepository,
                        itemRepository,
                        deckRepository,
                        wordSenseRepository,
                        Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void startSession_rejectsInvalidModeOrUnpublishedDeck() {
        UUID userId = UUID.randomUUID();
        UUID deckId = UUID.randomUUID();

        assertThatThrownBy(
                        () ->
                                service.startSession(
                                        userId,
                                        new StartTypingSessionRequest(
                                                deckId, "HACKED_MODE", "STANDARD")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        when(deckRepository.findActiveById(deckId)).thenReturn(Optional.empty());
        assertThatThrownBy(
                        () ->
                                service.startSession(
                                        userId,
                                        new StartTypingSessionRequest(
                                                deckId, "SPEED_STRIKE", "STANDARD")))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.RESOURCE_NOT_FOUND);

        when(deckRepository.findActiveById(deckId)).thenReturn(Optional.of(mock(Deck.class)));
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var started =
                service.startSession(
                        userId, new StartTypingSessionRequest(deckId, "SPEED_STRIKE", "STANDARD"));
        assertThat(started.sessionId()).isNotNull();
        assertThat(started.startedAt()).isEqualTo(NOW);
    }

    @Test
    void completeSession_usesPessimisticLockRejectsDoubleSubmitAndSavesBatch() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        UUID deckId = UUID.randomUUID();
        TypingSession session =
                new TypingSession(
                        sessionId,
                        userId,
                        deckId,
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));

        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId, userId))
                .thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var request =
                new CompleteTypingSessionRequest(
                        15_000,
                        2,
                        5,
                        50,
                        45,
                        List.of(
                                new CompleteTypingSessionRequest.ItemInput(
                                        UUID.randomUUID(), "CLEARED", 1200, 0),
                                new CompleteTypingSessionRequest.ItemInput(
                                        UUID.randomUUID(), "MISSED", 3000, 2)));

        TypingCompleteResponse response = service.completeSession(userId, sessionId, request);
        assertThat(response.score()).isEqualTo(475);
        assertThat(response.accuracyPct()).isEqualTo(90);
        verify(itemRepository).saveAll(any());

        // Second submission must fail with CONFLICT.
        assertThatThrownBy(() -> service.completeSession(userId, sessionId, request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.CONFLICT);
    }

    @Test
    void completeSession_rejectsNegativeValuesAndUnrealisticWpm() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        TypingSession session =
                new TypingSession(
                        sessionId,
                        userId,
                        UUID.randomUUID(),
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));
        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId, userId))
                .thenReturn(Optional.of(session));

        var negativeCombo = new CompleteTypingSessionRequest(5_000, 1, -1, 10, 10, List.of());
        assertThatThrownBy(() -> service.completeSession(userId, sessionId, negativeCombo))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        var unrealisticWpm = new CompleteTypingSessionRequest(1_000, 1, 1, 500, 500, List.of());
        assertThatThrownBy(() -> service.completeSession(userId, sessionId, unrealisticWpm))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void completeSession_acceptsValidClientScoreAndRejectsInflatedScore() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        TypingSession session =
                new TypingSession(
                        sessionId,
                        userId,
                        UUID.randomUUID(),
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));
        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId, userId))
                .thenReturn(Optional.of(session));
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        var items =
                List.of(
                        new CompleteTypingSessionRequest.ItemInput(
                                UUID.randomUUID(), "CLEARED", 1000, 0));
        var validWithScore = new CompleteTypingSessionRequest(12_000, 2, 12, 30, 30, items, 950);
        TypingCompleteResponse res = service.completeSession(userId, sessionId, validWithScore);
        assertThat(res.score()).isEqualTo(950);

        UUID sessionId2 = UUID.randomUUID();
        TypingSession session2 =
                new TypingSession(
                        sessionId2,
                        userId,
                        UUID.randomUUID(),
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));
        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId2, userId))
                .thenReturn(Optional.of(session2));

        var inflatedScore = new CompleteTypingSessionRequest(12_000, 2, 5, 10, 10, items, 99_999);
        assertThatThrownBy(() -> service.completeSession(userId, sessionId2, inflatedScore))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void completeSession_rejectsMaxComboGreaterThanCorrectKeystrokes() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        TypingSession session =
                new TypingSession(
                        sessionId,
                        userId,
                        UUID.randomUUID(),
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));
        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId, userId))
                .thenReturn(Optional.of(session));

        var impossibleCombo = new CompleteTypingSessionRequest(12_000, 2, 10, 0, 0, List.of(), 50);
        assertThatThrownBy(() -> service.completeSession(userId, sessionId, impossibleCombo))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void completeSession_rejectsUnknownWordSenseId() {
        UUID userId = UUID.randomUUID();
        UUID sessionId = UUID.randomUUID();
        TypingSession session =
                new TypingSession(
                        sessionId,
                        userId,
                        UUID.randomUUID(),
                        "SPEED_STRIKE",
                        "STANDARD",
                        NOW.minusSeconds(20));
        when(sessionRepository.findByIdAndUserIdForUpdate(sessionId, userId))
                .thenReturn(Optional.of(session));
        when(wordSenseRepository.countByIdIn(any())).thenReturn(0L);

        var items =
                List.of(
                        new CompleteTypingSessionRequest.ItemInput(
                                UUID.randomUUID(), "CLEARED", 1000, 0));
        var request = new CompleteTypingSessionRequest(12_000, 2, 5, 10, 10, items, 100);
        assertThatThrownBy(() -> service.completeSession(userId, sessionId, request))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
        verify(itemRepository, never()).saveAll(any());
    }

    @Test
    void getSummary_readsAggregateProjection() {
        UUID userId = UUID.randomUUID();
        when(sessionRepository.findCompletedSummaryByUserId(userId))
                .thenReturn(
                        new TypingSessionRepository.TypingSummaryProjection() {
                            @Override
                            public int getBestScore() {
                                return 900;
                            }

                            @Override
                            public int getBestWpm() {
                                return 72;
                            }

                            @Override
                            public double getAvgAccuracy() {
                                return 94.6;
                            }

                            @Override
                            public long getTotalSessions() {
                                return 4;
                            }
                        });

        TypingSummaryResponse summary = service.getSummary(userId);
        assertThat(summary.bestScore()).isEqualTo(900);
        assertThat(summary.bestWpm()).isEqualTo(72);
        assertThat(summary.avgAccuracy()).isEqualTo(95);
        assertThat(summary.totalSessions()).isEqualTo(4);
    }

    @Test
    void startSession_rejectsBurstOverLimit() {
        UUID userId = UUID.randomUUID();
        UUID deckId = UUID.randomUUID();
        when(deckRepository.findActiveById(deckId)).thenReturn(Optional.of(mock(Deck.class)));
        when(sessionRepository.save(any(TypingSession.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        var request = new StartTypingSessionRequest(deckId, "SPEED_STRIKE", "STANDARD");

        for (int i = 0; i < TypingSessionServiceImpl.MAX_STARTS_PER_MINUTE; i++) {
            service.startSession(userId, request);
        }

        assertThatThrownBy(() -> service.startSession(userId, request))
                .isInstanceOf(RateLimitExceededException.class)
                .extracting(ex -> ((RateLimitExceededException) ex).getErrorCode())
                .isEqualTo(ErrorCode.RATE_LIMITED);
    }
}
