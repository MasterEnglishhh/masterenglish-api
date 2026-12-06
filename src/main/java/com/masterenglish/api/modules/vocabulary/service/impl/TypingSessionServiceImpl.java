package com.masterenglish.api.modules.vocabulary.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.RateLimitExceededException;
import com.masterenglish.api.modules.vocabulary.dto.request.CompleteTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.request.StartTypingSessionRequest;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingCompleteResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingStartResponse;
import com.masterenglish.api.modules.vocabulary.dto.response.TypingSummaryResponse;
import com.masterenglish.api.modules.vocabulary.entity.TypingSession;
import com.masterenglish.api.modules.vocabulary.entity.TypingSessionItem;
import com.masterenglish.api.modules.vocabulary.repository.DeckRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionItemRepository;
import com.masterenglish.api.modules.vocabulary.repository.TypingSessionRepository;
import com.masterenglish.api.modules.vocabulary.repository.WordSenseRepository;
import com.masterenglish.api.modules.vocabulary.service.TypingSessionService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TypingSessionServiceImpl implements TypingSessionService {

    private static final Set<String> ALLOWED_MODES =
            Set.of("SPEED_STRIKE", "RECALL_RAIN", "ENDLESS");
    private static final Set<String> ALLOWED_DIFFICULTIES = Set.of("RELAXED", "STANDARD", "HARD");
    private static final Set<String> ALLOWED_OUTCOMES = Set.of("CLEARED", "MISSED");
    private static final int MAX_ITEMS_PER_SESSION = 500;
    static final int MAX_STARTS_PER_MINUTE = 30;
    private static final Duration START_WINDOW = Duration.ofMinutes(1);
    private static final int PRUNE_SOFT_THRESHOLD = 1_024;
    private static final long PRUNE_INTERVAL_MILLIS = 60_000L;

    private final TypingSessionRepository sessionRepository;
    private final TypingSessionItemRepository itemRepository;
    private final DeckRepository deckRepository;
    private final WordSenseRepository wordSenseRepository;
    private final Clock clock;
    private final Map<UUID, Deque<Instant>> startBuckets = new ConcurrentHashMap<>();
    private final AtomicLong lastPrunedMillis = new AtomicLong(0L);

    public TypingSessionServiceImpl(
            TypingSessionRepository sessionRepository, TypingSessionItemRepository itemRepository) {
        this(sessionRepository, itemRepository, null, null, Clock.systemUTC());
    }

    public TypingSessionServiceImpl(
            TypingSessionRepository sessionRepository,
            TypingSessionItemRepository itemRepository,
            DeckRepository deckRepository,
            Clock clock) {
        this(sessionRepository, itemRepository, deckRepository, null, clock);
    }

    @Autowired
    public TypingSessionServiceImpl(
            TypingSessionRepository sessionRepository,
            TypingSessionItemRepository itemRepository,
            DeckRepository deckRepository,
            WordSenseRepository wordSenseRepository,
            Clock clock) {
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.itemRepository = Objects.requireNonNull(itemRepository);
        this.deckRepository = deckRepository;
        this.wordSenseRepository = wordSenseRepository;
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional
    public TypingStartResponse startSession(UUID userId, StartTypingSessionRequest request) {
        checkStartRateLimit(userId);
        if (request == null
                || request.deckId() == null
                || request.mode() == null
                || !ALLOWED_MODES.contains(request.mode())
                || request.difficulty() == null
                || !ALLOWED_DIFFICULTIES.contains(request.difficulty())) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Thông tin khởi tạo phiên chơi không hợp lệ.");
        }
        if (deckRepository != null && deckRepository.findActiveById(request.deckId()).isEmpty()) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Không tìm thấy bộ thẻ từ vựng đang phát hành.");
        }
        TypingSession session =
                sessionRepository.save(
                        new TypingSession(
                                UUID.randomUUID(),
                                userId,
                                request.deckId(),
                                request.mode(),
                                request.difficulty(),
                                clock.instant()));
        return new TypingStartResponse(session.getId(), session.getStartedAt());
    }

    @Override
    @Transactional
    public TypingCompleteResponse completeSession(
            UUID userId, UUID sessionId, CompleteTypingSessionRequest request) {
        if (request == null) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Thiếu dữ liệu kết quả phiên chơi.");
        }
        TypingSession session =
                sessionRepository
                        .findByIdAndUserIdForUpdate(sessionId, userId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Không tìm thấy phiên chơi."));

        if ("COMPLETED".equals(session.getStatus())) {
            throw new BusinessException(ErrorCode.CONFLICT, "Phiên chơi này đã được hoàn tất.");
        }

        Instant now = clock.instant();
        long wallElapsedMs = Duration.between(session.getStartedAt(), now).toMillis();
        if (request.durationMs() < 500
                || request.waveReached() < 1
                || request.maxCombo() < 0
                || request.totalKeystrokes() < 0
                || request.correctKeystrokes() < 0
                || request.correctKeystrokes() > request.totalKeystrokes()
                || request.maxCombo() > request.correctKeystrokes()
                || request.durationMs() > wallElapsedMs + 30000) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Chỉ số phiên chơi không hợp lệ.");
        }

        double minutes = Math.max(request.durationMs() / 60000.0, 1.0 / 60.0);
        int wpm = (int) Math.round((request.correctKeystrokes() / 5.0) / minutes);
        if (wpm > 220) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Tốc độ gõ vượt ngưỡng hợp lệ.");
        }

        List<CompleteTypingSessionRequest.ItemInput> items = request.items();
        if (items != null && items.size() > MAX_ITEMS_PER_SESSION) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Số lượng từ trong phiên vượt giới hạn.");
        }

        List<TypingSessionItem> entities = List.of();
        if (items != null && !items.isEmpty()) {
            Set<UUID> senseIds = new HashSet<>();
            for (CompleteTypingSessionRequest.ItemInput item : items) {
                if (item == null
                        || item.wordSenseId() == null
                        || item.outcome() == null
                        || !ALLOWED_OUTCOMES.contains(item.outcome())
                        || item.typedMs() < 0
                        || item.mistakes() < 0) {
                    throw new BusinessException(
                            ErrorCode.VALIDATION_ERROR, "Dữ liệu kết quả từ không hợp lệ.");
                }
                senseIds.add(item.wordSenseId());
            }
            if (wordSenseRepository != null
                    && wordSenseRepository.countByIdIn(senseIds) != senseIds.size()) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Có từ vựng không tồn tại trong hệ thống.");
            }
            entities =
                    items.stream()
                            .map(
                                    item ->
                                            new TypingSessionItem(
                                                    UUID.randomUUID(),
                                                    session.getId(),
                                                    item.wordSenseId(),
                                                    item.outcome(),
                                                    item.typedMs(),
                                                    item.mistakes(),
                                                    now))
                            .toList();
        }

        int accuracy =
                request.totalKeystrokes() <= 0
                        ? 100
                        : (int)
                                Math.round(
                                        (request.correctKeystrokes() * 100.0)
                                                / request.totalKeystrokes());
        int fallbackScore = Math.max(0, request.correctKeystrokes() * 10 + request.maxCombo() * 5);
        int score;
        if (request.score() != null) {
            int clearedItems =
                    items == null
                            ? 0
                            : (int)
                                    items.stream()
                                            .filter(
                                                    item ->
                                                            item != null
                                                                    && "CLEARED"
                                                                            .equals(item.outcome()))
                                            .count();
            int maxAllowedScore =
                    Math.max(
                            fallbackScore,
                            request.correctKeystrokes() * 60
                                    + request.maxCombo() * 10
                                    + clearedItems * 200);
            if (request.score() < 0 || request.score() > maxAllowedScore) {
                throw new BusinessException(
                        ErrorCode.VALIDATION_ERROR, "Điểm số phiên chơi không hợp lệ.");
            }
            score = request.score();
        } else {
            score = fallbackScore;
        }

        session.complete(
                score,
                wpm,
                accuracy,
                request.maxCombo(),
                request.waveReached(),
                request.durationMs(),
                now);
        sessionRepository.save(session);

        if (!entities.isEmpty()) {
            itemRepository.saveAll(entities);
        }
        return new TypingCompleteResponse(
                session.getScore(), session.getWpm(), session.getAccuracyPct());
    }

    @Override
    @Transactional(readOnly = true)
    public TypingSummaryResponse getSummary(UUID userId) {
        TypingSessionRepository.TypingSummaryProjection summary =
                sessionRepository.findCompletedSummaryByUserId(userId);
        if (summary == null || summary.getTotalSessions() == 0) {
            return new TypingSummaryResponse(0, 0, 100, 0);
        }
        return new TypingSummaryResponse(
                summary.getBestScore(),
                summary.getBestWpm(),
                (int) Math.round(summary.getAvgAccuracy()),
                (int) summary.getTotalSessions());
    }

    private void checkStartRateLimit(UUID userId) {
        Instant now = clock.instant();
        Instant cutoff = now.minus(START_WINDOW);
        pruneIfNeeded(now, cutoff);
        Deque<Instant> timestamps =
                startBuckets.computeIfAbsent(userId, ignored -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst().isBefore(cutoff)) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= MAX_STARTS_PER_MINUTE) {
                Instant oldest = timestamps.peekFirst();
                long retryAfter =
                        oldest == null
                                ? START_WINDOW.toSeconds()
                                : Math.max(
                                        1L,
                                        Duration.between(now, oldest.plus(START_WINDOW))
                                                .toSeconds());
                throw new RateLimitExceededException(
                        retryAfter, "Bạn khởi tạo phiên chơi quá nhanh. Vui lòng thử lại sau.");
            }
            timestamps.addLast(now);
        }
    }

    private void pruneIfNeeded(Instant now, Instant cutoff) {
        if (startBuckets.size() < PRUNE_SOFT_THRESHOLD) {
            return;
        }
        long nowMillis = now.toEpochMilli();
        long prev = lastPrunedMillis.get();
        if (nowMillis - prev < PRUNE_INTERVAL_MILLIS
                || !lastPrunedMillis.compareAndSet(prev, nowMillis)) {
            return;
        }
        startBuckets
                .entrySet()
                .removeIf(
                        entry -> {
                            Deque<Instant> deque = entry.getValue();
                            synchronized (deque) {
                                while (!deque.isEmpty() && deque.peekFirst().isBefore(cutoff)) {
                                    deque.pollFirst();
                                }
                                return deque.isEmpty();
                            }
                        });
    }
}
