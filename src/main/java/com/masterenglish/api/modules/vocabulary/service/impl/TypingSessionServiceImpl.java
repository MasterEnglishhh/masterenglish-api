package com.masterenglish.api.modules.vocabulary.service.impl;

import com.masterenglish.api.modules.vocabulary.dto.request.CompleteTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.request.StartTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingCompleteResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingStartResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingSummaryResponse;
import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import com.masterenglish.api.modules.vocabulary.entity.TypingSessionItem;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionItemRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import com.masterenglish.api.modules.vocabulary.service.TypingSessionService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class TypingSessionServiceImpl implements TypingSessionService {

    private final TypingSessionRepository sessionRepository;
    private final TypingSessionItemRepository itemRepository;

    public TypingSessionServiceImpl(
            TypingSessionRepository sessionRepository, TypingSessionItemRepository itemRepository) {
        this.sessionRepository = sessionRepository;
        this.itemRepository = itemRepository;
    }

    @Override
    @Transactional
    public TypingStartResponse startSession(UUID userId, StartTypingSessionRequest request) {
        if (request.deckId() == null || request.mode() == null || request.difficulty() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Missing deckId, mode, or difficulty");
        }
        TypingSession session =
                sessionRepository.save(
                        new TypingSession(
                                UUID.randomUUID(),
                                userId,
                                request.deckId(),
                                request.mode(),
                                request.difficulty(),
                                Instant.now()));
        return new TypingStartResponse(session.getId(), session.getStartedAt());
    }

    @Override
    @Transactional
    public TypingCompleteResponse completeSession(
            UUID userId, UUID sessionId, CompleteTypingSessionRequest request) {
        TypingSession session =
                sessionRepository
                        .findByIdAndUserId(sessionId, userId)
                        .orElseThrow(
                                () ->
                                        new ResponseStatusException(
                                                HttpStatus.NOT_FOUND, "Session not found"));

        if ("COMPLETED".equals(session.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Session already completed");
        }

        Instant now = Instant.now();
        long wallElapsedMs = Duration.between(session.getStartedAt(), now).toMillis();
        if (request.durationMs() < 500
                || request.correctKeystrokes() > request.totalKeystrokes()
                || request.durationMs() > wallElapsedMs + 30000) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Invalid typing session metrics");
        }

        double minutes = Math.max(request.durationMs() / 60000.0, 1.0 / 60.0);
        int wpm = (int) Math.round((request.correctKeystrokes() / 5.0) / minutes);
        if (wpm > 220) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unrealistic WPM detected");
        }

        int accuracy =
                request.totalKeystrokes() <= 0
                        ? 100
                        : (int)
                                Math.round(
                                        (request.correctKeystrokes() * 100.0)
                                                / request.totalKeystrokes());
        int score = Math.max(0, request.correctKeystrokes() * 10 + request.maxCombo() * 5);

        session.complete(
                score,
                wpm,
                accuracy,
                request.maxCombo(),
                request.waveReached(),
                request.durationMs(),
                now);
        sessionRepository.save(session);

        if (request.items() != null) {
            for (CompleteTypingSessionRequest.ItemInput item : request.items()) {
                itemRepository.save(
                        new TypingSessionItem(
                                UUID.randomUUID(),
                                session.getId(),
                                item.wordSenseId(),
                                item.outcome(),
                                item.typedMs(),
                                item.mistakes()));
            }
        }
        return new TypingCompleteResponse(
                session.getScore(), session.getWpm(), session.getAccuracyPct());
    }

    @Override
    @Transactional(readOnly = true)
    public TypingSummaryResponse getSummary(UUID userId) {
        List<TypingSession> completed =
                sessionRepository.findByUserIdAndStatusOrderByCompletedAtDesc(userId, "COMPLETED");
        int bestScore = completed.stream().mapToInt(TypingSession::getScore).max().orElse(0);
        int bestWpm = completed.stream().mapToInt(TypingSession::getWpm).max().orElse(0);
        int avgAccuracy =
                completed.isEmpty()
                        ? 100
                        : (int)
                                Math.round(
                                        completed.stream()
                                                .mapToInt(TypingSession::getAccuracyPct)
                                                .average()
                                                .orElse(100));
        return new TypingSummaryResponse(bestScore, bestWpm, avgAccuracy, completed.size());
    }
}
