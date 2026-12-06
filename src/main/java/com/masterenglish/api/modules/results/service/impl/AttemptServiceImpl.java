package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.error.StaleSealSelectionException;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.events.PracticeEvents.PracticeSetSeal;
import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.common.events.PracticeEvents.TopicSeal;
import com.masterenglish.api.modules.results.dto.request.SaveAnswerRequest;
import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSubmitResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptSummaryResponse;
import com.masterenglish.api.modules.results.dto.response.SaveAnswerResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AnswerSlotRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHistoryRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.LockAttemptRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.OpenAttemptRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PartBreakdownRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ReplayRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultAnswerRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.SavedAnswerRow;
import com.masterenglish.api.modules.results.service.AttemptRateLimitStore;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.GradingOutcome;
import com.masterenglish.api.modules.results.service.LockedAttempt;
import com.masterenglish.api.modules.results.service.StartResult;
import com.masterenglish.api.modules.results.service.SubmitReason;
import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Service
public class AttemptServiceImpl implements AttemptService {

    private static final int MIN_QUESTION_COUNT = 1;
    private static final int MAX_QUESTION_COUNT = 100;
    private static final int MIN_MIXED_TOPICS = 2;
    private static final int MAX_MIXED_TOPICS = 10;
    private static final int MAX_ACTIVE_IDS_IN_ERROR = 10;
    private static final int MAX_STALE_SEAL_RETRIES = 2;
    private static final Set<String> ALLOWED_STATUSES =
            Set.of("IN_PROGRESS", "SUBMITTED", "ABANDONED");
    private static final Set<String> ALLOWED_SOURCE_TYPES =
            Set.of("GRAMMAR_TOPIC", "MIXED_GRAMMAR", "PRACTICE_SET", "MISTAKES");
    private static final Set<String> ALLOWED_CATEGORIES = Set.of("GRAMMAR", "VOCABULARY", "TOEIC");
    private static final Pattern UUID_PATTERN =
            Pattern.compile(
                    "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern ATTEMPTS_C2_PATTERN =
            Pattern.compile("\\battempts_c2\\b", Pattern.CASE_INSENSITIVE);

    private final IdentityEvents identityEvents;
    private final PracticeEvents practiceEvents;
    private final ContentEvents contentEvents;
    private final AttemptRepository attempts;
    private final AttemptGradingEngine gradingEngine;
    private final TransactionTemplate tx;
    private final TransactionTemplate readOnlyTx;
    private final JsonMapper jsonMapper;
    private final Clock clock;
    private final AttemptRateLimiter rateLimiter;
    private final ResultsQueryWindow queryWindow;
    private final com.masterenglish.api.common.events.LearningEvents learningEvents;

    @Autowired
    public AttemptServiceImpl(
            IdentityEvents identityEvents,
            PracticeEvents practiceEvents,
            ContentEvents contentEvents,
            AttemptRepository attempts,
            AttemptGradingEngine gradingEngine,
            PlatformTransactionManager transactionManager,
            JsonMapper jsonMapper,
            Clock clock,
            ResultsQueryWindow queryWindow,
            com.masterenglish.api.common.events.LearningEvents learningEvents,
            ObjectProvider<AttemptRateLimitStore> attemptRateLimitStore) {
        this.identityEvents = identityEvents;
        this.practiceEvents = practiceEvents;
        this.contentEvents = contentEvents;
        this.attempts = attempts;
        this.gradingEngine = gradingEngine;
        this.tx = new TransactionTemplate(transactionManager);
        this.readOnlyTx = new TransactionTemplate(transactionManager);
        this.readOnlyTx.setReadOnly(true);
        this.jsonMapper = jsonMapper;
        this.clock = clock;
        this.rateLimiter =
                new AttemptRateLimiter(
                        clock,
                        attemptRateLimitStore != null
                                ? attemptRateLimitStore.getIfAvailable()
                                : null);
        this.queryWindow = queryWindow;
        this.learningEvents = learningEvents;
    }

    @Override
    public StartResult start(UUID userId, String idempotencyKey, StartAttemptRequest request) {
        UUID requestId = parseIdempotencyKey(idempotencyKey);
        validateStartRequest(request);
        String mode =
                request.mode() == null || request.mode().isBlank() ? "PRACTICE" : request.mode();
        String requestHash = RequestHasher.hash(request);

        for (int attempt = 0; ; attempt++) {
            try {
                // Only the first attempt is charged; stale-seal retries reuse the same request.
                boolean chargeRateLimit = attempt == 0;
                StartTxOutcome outcome =
                        tx.execute(
                                status ->
                                        doStart(
                                                userId,
                                                requestId,
                                                requestHash,
                                                mode,
                                                request,
                                                chargeRateLimit));
                if (outcome.createdResult() != null) {
                    return outcome.createdResult();
                }
                return StartResult.of(mapActiveAttempt(outcome.replayRows()), false);
            } catch (StaleSealSelectionException ex) {
                if (attempt >= MAX_STALE_SEAL_RETRIES) {
                    throw new BusinessException(
                            ErrorCode.CONFLICT,
                            "Question sources changed concurrently. Please retry.");
                }
            } catch (DataIntegrityViolationException ex) {
                if (isAttemptsC2Violation(ex)) {
                    LoadedActiveAttempt loaded =
                            tx.execute(status -> replay(userId, requestId, request));
                    return StartResult.of(mapActiveAttempt(loaded), false);
                }
                throw ex;
            }
        }
    }

    @Override
    public PageResponse<AttemptSummaryResponse> listAttempts(
            UUID userId, String status, String sourceType, String category, Pageable pageable) {
        return listAttempts(
                userId,
                new com.masterenglish.api.modules.results.dto.request.AttemptHistoryQuery(
                        status, sourceType, category, null, null, null, null, null),
                pageable);
    }

    @Override
    public PageResponse<AttemptSummaryResponse> listAttempts(
            UUID userId,
            com.masterenglish.api.modules.results.dto.request.AttemptHistoryQuery query,
            Pageable pageable) {
        String status = query.status(),
                sourceType = query.sourceType(),
                category = query.category();
        String normalizedStatus =
                normalizeFilter(status, ALLOWED_STATUSES, "Unsupported attempt status filter.");
        String normalizedSourceType =
                normalizeFilter(sourceType, ALLOWED_SOURCE_TYPES, "Unsupported sourceType filter.");
        String normalizedCategory =
                normalizeFilter(category, ALLOWED_CATEGORIES, "Unsupported category filter.");
        if (query.partNumber() != null) {
            if (query.partNumber() < 1
                    || query.partNumber() > 7
                    || (normalizedCategory != null && !"TOEIC".equals(normalizedCategory)))
                throw validation("partNumber must be 1 to 7 and category TOEIC.");
            normalizedCategory = "TOEIC";
        }
        ResultsQueryWindow.Window window =
                queryWindow.resolve(userId, query.from(), query.to(), query.timezone(), false);
        Page<AttemptHistoryRow> page =
                attempts.findHistory(
                        userId,
                        normalizedStatus != null,
                        normalizedStatus == null ? "" : normalizedStatus,
                        normalizedSourceType != null,
                        normalizedSourceType == null ? "" : normalizedSourceType,
                        normalizedCategory != null,
                        normalizedCategory == null ? "" : normalizedCategory,
                        window.startInclusive() != null,
                        window.startInclusive(),
                        window.endExclusive(),
                        query.partNumber() == null ? 0 : query.partNumber(),
                        query.topicId() != null,
                        query.topicId() == null ? new UUID(0, 0) : query.topicId(),
                        query.sourceSetId() != null,
                        query.sourceSetId() == null ? new UUID(0, 0) : query.sourceSetId(),
                        pageable);
        return PageResponse.from(page, AttemptServiceImpl::toSummaryResponse);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean existsOwnedAttempt(UUID userId, UUID attemptId) {
        return attempts.existsByIdAndUserId(attemptId, userId);
    }

    private static String normalizeFilter(String raw, Set<String> allowed, String errorMessage) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw validation(errorMessage);
        }
        return normalized;
    }

    private static AttemptSummaryResponse toSummaryResponse(AttemptHistoryRow row) {
        List<UUID> topicIds =
                row.getTopicIds() != null && row.getTopicIds().length > 0
                        ? List.of(row.getTopicIds())
                        : (row.getSourceTopicId() != null
                                ? List.of(row.getSourceTopicId())
                                : List.of());
        Integer score;
        if (!"SUBMITTED".equals(row.getStatus()) || "TOEIC".equals(row.getCategory())) {
            score = null;
        } else if (row.getScoringVersion() == 1) {
            score = row.getScore();
        } else {
            score =
                    row.getCorrectCount() == null
                            ? null
                            : AttemptGradingEngine.percent(
                                    row.getCorrectCount(), row.getTotalCount());
        }
        return new AttemptSummaryResponse(
                row.getId(),
                row.getCategory(),
                row.getSourceType(),
                row.getSourceSetId(),
                topicIds,
                row.getStatus(),
                row.getTotalCount(),
                row.getCorrectCount(),
                score,
                row.getStartedAt(),
                row.getSubmittedAt(),
                row.getHistoryAt(),
                row.getEffectiveFinishedAt(),
                row.getAnsweredCount(),
                row.getAnsweredCount() == null || row.getCorrectCount() == null
                        ? null
                        : row.getAnsweredCount() - row.getCorrectCount(),
                row.getAnsweredCount() == null
                        ? null
                        : row.getTotalCount() - row.getAnsweredCount(),
                "SUBMITTED".equals(row.getStatus()) && row.getCorrectCount() != null
                        ? AttemptGradingEngine.percent(row.getCorrectCount(), row.getTotalCount())
                        : null,
                row.getDurationSeconds(),
                row.getPartNumbers() == null ? List.of() : List.of(row.getPartNumbers()),
                row.getAttemptMode(),
                row.getListeningCorrect(),
                row.getReadingCorrect());
    }

    @Override
    public ActiveAttemptResponse get(UUID userId, UUID attemptId) {
        LoadedActiveAttempt loaded =
                readOnlyTx.execute(
                        status -> {
                            AttemptHeaderRow header = requireHeader(attemptId, userId);
                            if (isOverdue(header.getStatus(), header.getDeadlineAt(), now())) {
                                return null;
                            }
                            return fetchActiveAttemptRows(header);
                        });
        if (loaded == null) {
            loaded =
                    tx.execute(
                            status -> {
                                gradeOverdueIfStillOpen(attemptId, userId, now());
                                return fetchActiveAttemptRows(requireHeader(attemptId, userId));
                            });
        }
        return mapActiveAttempt(loaded);
    }

    /**
     * B18: an untimed attempt idle for seven days is abandoned by the first write that finds it.
     * The check reads the row that write already locked, so a normal write runs no extra SQL.
     */
    private boolean abandonIfIdle(LockAttemptRow locked, Instant now) {
        boolean idle =
                "IN_PROGRESS".equals(locked.getStatus())
                        && locked.getDeadlineAt() == null
                        && !locked.getLastActiveAt()
                                .isAfter(now.minus(ResultsLimits.ABANDON_AFTER));
        if (idle) {
            attempts.abandonAttempt(locked.getId(), now);
        }
        return idle;
    }

    /**
     * Refusal of an attempt that the idle check just abandoned. The abandonment must commit with
     * the 409, so submit keeps its transaction on this exception.
     */
    static final class AttemptNotOpenException extends BusinessException {

        AttemptNotOpenException(String status) {
            super(
                    ErrorCode.ATTEMPT_NOT_OPEN,
                    "The attempt is no longer open.",
                    Map.of("attemptStatus", status));
        }
    }

    @Override
    public SaveAnswerResponse saveAnswer(
            UUID userId,
            UUID attemptId,
            UUID snapshotId,
            String idempotencyKey,
            SaveAnswerRequest request) {
        UUID requestId = parseIdempotencyKey(idempotencyKey);
        if (request == null || request.expectedVersion() == null || request.expectedVersion() < 0) {
            throw validation("expectedVersion must be a non-negative integer.");
        }
        rateLimiter.checkSaveAnswer(userId);
        SaveAnswerOutcome outcome =
                tx.execute(
                        status -> doSaveAnswer(userId, attemptId, snapshotId, requestId, request));
        if (outcome.closedStatus() != null) {
            throw new BusinessException(
                    ErrorCode.ATTEMPT_NOT_OPEN,
                    "The attempt is no longer open.",
                    Map.of("attemptStatus", outcome.closedStatus()));
        }
        return outcome.response();
    }

    private SaveAnswerOutcome doSaveAnswer(
            UUID userId,
            UUID attemptId,
            UUID snapshotId,
            UUID requestId,
            SaveAnswerRequest request) {
        LockAttemptRow locked =
                attempts.lockAttemptForUpdate(attemptId, userId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Attempt not found."));
        Instant now = now();
        if (abandonIfIdle(locked, now)) {
            return SaveAnswerOutcome.closed("ABANDONED");
        }
        if ("IN_PROGRESS".equals(locked.getStatus())
                && locked.getDeadlineAt() != null
                && !locked.getDeadlineAt().isAfter(now)) {
            gradingEngine.grade(toLockedAttempt(locked), SubmitReason.TIME_LIMIT, now);
            return SaveAnswerOutcome.closed("SUBMITTED");
        }
        if (!"IN_PROGRESS".equals(locked.getStatus())) {
            return SaveAnswerOutcome.closed(locked.getStatus());
        }

        String selectedOptionStr =
                request.selectedOptionId() == null ? null : request.selectedOptionId().toString();
        AnswerSlotRow slot =
                attempts.lockAnswerSlot(attemptId, snapshotId, selectedOptionStr)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Question snapshot not found in attempt."));
        if (!slot.getOptionOk()) {
            throw new BusinessException(
                    ErrorCode.OPTION_NOT_IN_SNAPSHOT,
                    "Selected option does not belong to this question snapshot.");
        }

        int expectedVersion = request.expectedVersion();
        if (requestId.equals(slot.getLastRequestId())) {
            if (Objects.equals(request.selectedOptionId(), slot.getSelectedOptionId())
                    && slot.getVersion() == expectedVersion + 1) {
                return SaveAnswerOutcome.saved(
                        new SaveAnswerResponse(
                                snapshotId,
                                slot.getSelectedOptionId(),
                                slot.getVersion(),
                                slot.getAnsweredAt()));
            }
            throw new BusinessException(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different answer payload.");
        }

        if (slot.getVersion() != expectedVersion) {
            Map<String, Object> details = new HashMap<>();
            details.put("currentVersion", slot.getVersion());
            details.put("currentSelectedOptionId", slot.getSelectedOptionId());
            throw new BusinessException(
                    ErrorCode.VERSION_CONFLICT,
                    "The answer was changed by another request.",
                    details);
        }

        int updated =
                attempts.updateAnswerCas(
                        attemptId, snapshotId, selectedOptionStr, requestId, expectedVersion, now);
        if (updated != 1) {
            throw new IllegalStateException(
                    "Expected 1 updated answer slot for attempt "
                            + attemptId
                            + " snapshot "
                            + snapshotId
                            + ", got "
                            + updated);
        }
        attempts.touchLastActiveAt(attemptId, now);

        Instant answeredAt = request.selectedOptionId() == null ? null : now;
        return SaveAnswerOutcome.saved(
                new SaveAnswerResponse(
                        snapshotId, request.selectedOptionId(), expectedVersion + 1, answeredAt));
    }

    @Override
    @Transactional(noRollbackFor = AttemptNotOpenException.class)
    public AttemptSubmitResponse submit(UUID userId, UUID attemptId) {
        LockAttemptRow locked =
                attempts.lockAttemptForUpdate(attemptId, userId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Attempt not found."));
        if (abandonIfIdle(locked, now())) {
            throw new AttemptNotOpenException("ABANDONED");
        }
        String status = locked.getStatus();
        if ("ABANDONED".equals(status)) {
            throw new AttemptNotOpenException(status);
        }
        if ("SUBMITTED".equals(status)) {
            ResultHeaderRow header =
                    attempts.findHeaderForResult(attemptId, userId)
                            .orElseThrow(
                                    () ->
                                            new BusinessException(
                                                    ErrorCode.RESOURCE_NOT_FOUND,
                                                    "Attempt not found."));
            List<PartBreakdownRow> partRows =
                    "TOEIC".equals(header.getCategory())
                            ? attempts.findPartBreakdownForResult(attemptId)
                            : List.of();
            return new AttemptSubmitResponse(
                    attemptId,
                    "SUBMITTED",
                    AttemptResultMapper.toSummary(header, partRows),
                    resultsUrl(attemptId));
        }
        Instant now = now();
        rateLimiter.checkSubmit(userId);
        SubmitReason reason =
                locked.getDeadlineAt() != null && !locked.getDeadlineAt().isAfter(now)
                        ? SubmitReason.TIME_LIMIT
                        : SubmitReason.MANUAL;
        GradingOutcome outcome = gradingEngine.grade(toLockedAttempt(locked), reason, now);
        return new AttemptSubmitResponse(
                attemptId,
                "SUBMITTED",
                AttemptResultMapper.toSummary(outcome),
                resultsUrl(attemptId));
    }

    @Override
    public AttemptResultResponse results(UUID userId, UUID attemptId) {
        LoadedResult loaded =
                readOnlyTx.execute(
                        status -> {
                            ResultHeaderRow header = requireResultHeader(attemptId, userId);
                            if (isOverdue(header.getStatus(), header.getDeadlineAt(), now())) {
                                return null;
                            }
                            requireSubmittedStatus(header.getStatus());
                            return fetchResultRows(header);
                        });
        if (loaded == null) {
            loaded =
                    tx.execute(
                            status -> {
                                gradeOverdueIfStillOpen(attemptId, userId, now());
                                ResultHeaderRow header = requireResultHeader(attemptId, userId);
                                requireSubmittedStatus(header.getStatus());
                                return fetchResultRows(header);
                            });
        }
        return AttemptResultMapper.map(
                loaded.header(),
                loaded.groups(),
                loaded.questions(),
                loaded.options(),
                loaded.answers(),
                jsonMapper);
    }

    private void gradeOverdueIfStillOpen(UUID attemptId, UUID userId, Instant now) {
        Optional<LockAttemptRow> maybeLocked = attempts.lockAttemptForUpdate(attemptId, userId);
        if (maybeLocked.isEmpty()) {
            return;
        }
        LockAttemptRow locked = maybeLocked.get();
        if ("IN_PROGRESS".equals(locked.getStatus())
                && locked.getDeadlineAt() != null
                && !locked.getDeadlineAt().isAfter(now)) {
            gradingEngine.grade(toLockedAttempt(locked), SubmitReason.TIME_LIMIT, now);
        }
    }

    private static LockedAttempt toLockedAttempt(OpenAttemptRow row) {
        return new LockedAttempt(
                row.getId(),
                row.getUserId(),
                row.getCategory(),
                row.getSourceType(),
                row.getScoringVersion(),
                row.getTotalCount(),
                row.getStartedAt(),
                row.getDeadlineAt());
    }

    private static String resultsUrl(UUID attemptId) {
        return "/api/v1/attempts/" + attemptId + "/results";
    }

    private static LockedAttempt toLockedAttempt(LockAttemptRow row) {
        return new LockedAttempt(
                row.getId(),
                row.getUserId(),
                row.getCategory(),
                row.getSourceType(),
                row.getScoringVersion(),
                row.getTotalCount(),
                row.getStartedAt(),
                row.getDeadlineAt());
    }

    private record SaveAnswerOutcome(SaveAnswerResponse response, String closedStatus) {
        static SaveAnswerOutcome saved(SaveAnswerResponse response) {
            return new SaveAnswerOutcome(response, null);
        }

        static SaveAnswerOutcome closed(String status) {
            return new SaveAnswerOutcome(null, status);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public URI mediaLocation(UUID userId, UUID attemptId, UUID mediaAssetId) {
        if (!attempts.existsByIdAndUserId(attemptId, userId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found.");
        }
        if (!attempts.hasAccessibleMediaRef(attemptId, userId, mediaAssetId)) {
            throw new BusinessException(
                    ErrorCode.RESOURCE_NOT_FOUND, "Media not found in this attempt.");
        }
        return contentEvents
                .mediaPlaybackLocation(mediaAssetId)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.SERVICE_UNAVAILABLE, "Media is unavailable."));
    }

    private StartTxOutcome doStart(
            UUID userId,
            UUID requestId,
            String requestHash,
            String mode,
            StartAttemptRequest request,
            boolean chargeRateLimit) {
        identityEvents.verifyAndLockUser(userId);

        Optional<ReplayRow> existing = attempts.findReplayRow(userId, requestId);
        if (existing.isPresent()) {
            return new StartTxOutcome(null, replayExisting(userId, request, existing.get()));
        }

        if (chargeRateLimit) {
            rateLimiter.checkStart(userId);
        }

        Instant now = now();
        attempts.abandonIdleAttempts(userId, now.minus(ResultsLimits.ABANDON_AFTER), now);

        List<OpenAttemptRow> open = attempts.lockOpenAttempts(userId);
        List<OpenAttemptRow> remainingOpen = new ArrayList<>();
        for (OpenAttemptRow row : open) {
            if (row.getDeadlineAt() != null && !row.getDeadlineAt().isAfter(now)) {
                gradingEngine.grade(toLockedAttempt(row), SubmitReason.TIME_LIMIT, now);
            } else {
                remainingOpen.add(row);
            }
        }
        if (remainingOpen.size() >= ResultsLimits.MAX_OPEN_ATTEMPTS) {
            List<UUID> activeIds =
                    remainingOpen.stream()
                            .sorted(
                                    Comparator.comparing(OpenAttemptRow::getLastActiveAt)
                                            .reversed()
                                            .thenComparing(OpenAttemptRow::getId))
                            .limit(MAX_ACTIVE_IDS_IN_ERROR)
                            .map(OpenAttemptRow::getId)
                            .toList();
            throw new BusinessException(
                    ErrorCode.OPEN_ATTEMPT_LIMIT_REACHED,
                    "Too many attempts in progress. Submit an open attempt to start a new one.",
                    Map.of(
                            "openAttemptCount",
                            remainingOpen.size(),
                            "maxOpenAttempts",
                            ResultsLimits.MAX_OPEN_ATTEMPTS,
                            "activeAttemptIds",
                            activeIds));
        }

        SourceRequest src = request.source();
        SealSource seal;
        List<UUID> selectedMistakes = List.of();
        if ("MISTAKES".equals(src.type())) {
            selectedMistakes =
                    src.mistakeIds().stream().sorted(Comparator.comparing(UUID::toString)).toList();
            var owned = learningEvents.findOwnedMistakeSources(userId, selectedMistakes);
            var categories =
                    owned.stream()
                            .map(
                                    com.masterenglish.api.common.events.LearningEvents
                                                    .OwnedMistakeSource
                                            ::category)
                            .distinct()
                            .toList();
            if (categories.size() != 1) throw validation("Mistakes must belong to one category.");
            var prepared =
                    practiceEvents.prepareMistakeSeal(
                            requestId,
                            categories.getFirst(),
                            owned.stream()
                                    .map(
                                            com.masterenglish.api.common.events.LearningEvents
                                                            .OwnedMistakeSource
                                                    ::questionId)
                                    .toList());
            if (!prepared.unavailableQuestionIds().isEmpty()) {
                var invalid =
                        owned.stream()
                                .filter(
                                        r ->
                                                prepared.unavailableQuestionIds()
                                                        .contains(r.questionId()))
                                .map(
                                        com.masterenglish.api.common.events.LearningEvents
                                                        .OwnedMistakeSource
                                                ::mistakeId)
                                .toList();
                throw new BusinessException(
                        ErrorCode.MISTAKE_SOURCE_UNAVAILABLE,
                        "Some selected questions are no longer available.",
                        Map.of(
                                "requestedCount",
                                owned.size(),
                                "availableCount",
                                owned.size() - invalid.size(),
                                "unavailableMistakeIds",
                                invalid));
            }
            if (prepared.expandedQuestionCount() > 200)
                throw new BusinessException(
                        ErrorCode.MISTAKE_EXPANSION_LIMIT_EXCEEDED,
                        "Whole question groups exceed the attempt limit.",
                        Map.of(
                                "expandedQuestionCount",
                                prepared.expandedQuestionCount(),
                                "maxQuestionCount",
                                200));
            seal = Objects.requireNonNull(prepared.source());
        } else {
            SealRequest sealRequest = toSealRequest(userId, src, request.questionCount());
            seal = practiceEvents.prepareSeal(requestId, sealRequest);
        }

        Integer effectiveTimeLimitSeconds;
        if ("PRACTICE".equals(mode)) {
            effectiveTimeLimitSeconds = request.timeLimitSeconds();
        } else {
            effectiveTimeLimitSeconds =
                    seal.timeLimitSeconds() != null ? seal.timeLimitSeconds() : 7200;
        }
        Instant deadlineAt =
                effectiveTimeLimitSeconds != null
                        ? now.plusSeconds(effectiveTimeLimitSeconds)
                        : null;

        UUID attemptId = UUID.randomUUID();
        SnapshotBuilder.BuiltSnapshot built =
                SnapshotBuilder.build(
                        attemptId,
                        requestId,
                        userId,
                        now,
                        mode,
                        requestHash,
                        src.type(),
                        src.topicId(),
                        src.topicIds(),
                        seal,
                        jsonMapper,
                        selectedMistakes,
                        src.partNumbers(),
                        effectiveTimeLimitSeconds,
                        deadlineAt);

        attempts.insertAttempt(built.attemptRow());
        attempts.insertSourceTopics(attemptId, built.sourceTopicIds());
        attempts.insertGroupSnapshots(attemptId, built.groupRows());
        attempts.insertQuestionSnapshotsAndEmptyAnswerSlots(attemptId, built.questionRows(), now);
        attempts.insertOptions(attemptId, built.optionRows());
        attempts.insertMediaRefs(attemptId, built.mediaAssetIds());
        if (!selectedMistakes.isEmpty())
            learningEvents.recordMistakeAttempt(userId, attemptId, selectedMistakes);

        return new StartTxOutcome(StartResult.of(built.activeResponse(), true), null);
    }

    private LoadedActiveAttempt replay(UUID userId, UUID requestId, StartAttemptRequest request) {
        ReplayRow row =
                attempts.findReplayRow(userId, requestId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Attempt missing after unique conflict"));
        return replayExisting(userId, request, row);
    }

    private LoadedActiveAttempt replayExisting(
            UUID userId, StartAttemptRequest request, ReplayRow row) {
        if (!RequestHasher.matches(row.getRequestHash(), request)) {
            throw new BusinessException(
                    ErrorCode.IDEMPOTENCY_CONFLICT,
                    "Idempotency-Key was already used with a different payload.");
        }
        return loadActiveAttemptRowsAutoSubmittingOverdue(row.getId(), userId);
    }

    private record StartTxOutcome(StartResult createdResult, LoadedActiveAttempt replayRows) {}

    private LoadedActiveAttempt loadActiveAttemptRowsAutoSubmittingOverdue(
            UUID attemptId, UUID userId) {
        AttemptHeaderRow header = requireHeader(attemptId, userId);
        Instant now = now();
        if (isOverdue(header.getStatus(), header.getDeadlineAt(), now)) {
            gradeOverdueIfStillOpen(attemptId, userId, now);
            header = requireHeader(attemptId, userId);
        }
        return fetchActiveAttemptRows(header);
    }

    private AttemptHeaderRow requireHeader(UUID attemptId, UUID userId) {
        return attempts.findHeader(attemptId, userId)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found."));
    }

    private ResultHeaderRow requireResultHeader(UUID attemptId, UUID userId) {
        return attempts.findHeaderForResult(attemptId, userId)
                .orElseThrow(
                        () ->
                                new BusinessException(
                                        ErrorCode.RESOURCE_NOT_FOUND, "Attempt not found."));
    }

    private static boolean isOverdue(String status, Instant deadlineAt, Instant now) {
        return "IN_PROGRESS".equals(status) && deadlineAt != null && !deadlineAt.isAfter(now);
    }

    private static void requireSubmittedStatus(String status) {
        if (!"SUBMITTED".equals(status)) {
            throw new BusinessException(
                    ErrorCode.ATTEMPT_NOT_SUBMITTED,
                    "Results are available only after the attempt is submitted.",
                    Map.of("attemptStatus", status));
        }
    }

    private LoadedActiveAttempt fetchActiveAttemptRows(AttemptHeaderRow header) {
        UUID attemptId = header.getId();
        return new LoadedActiveAttempt(
                header,
                attempts.findPublicGroups(attemptId),
                attempts.findPublicQuestions(attemptId),
                attempts.findPublicOptions(attemptId),
                attempts.findSavedAnswers(attemptId));
    }

    private LoadedResult fetchResultRows(ResultHeaderRow header) {
        UUID attemptId = header.getId();
        return new LoadedResult(
                header,
                attempts.findGroupsForResult(attemptId),
                attempts.findQuestionsForResult(attemptId),
                attempts.findOptionsForResult(attemptId),
                attempts.findAnswersForResult(attemptId));
    }

    private ActiveAttemptResponse mapActiveAttempt(LoadedActiveAttempt loaded) {
        return ActiveAttemptMapper.map(
                loaded.header(),
                loaded.groups(),
                loaded.questions(),
                loaded.options(),
                loaded.savedAnswers(),
                jsonMapper);
    }

    private record LoadedActiveAttempt(
            AttemptHeaderRow header,
            List<PublicGroupRow> groups,
            List<PublicQuestionRow> questions,
            List<PublicOptionRow> options,
            List<SavedAnswerRow> savedAnswers) {}

    private record LoadedResult(
            ResultHeaderRow header,
            List<ResultGroupRow> groups,
            List<ResultQuestionRow> questions,
            List<ResultOptionRow> options,
            List<ResultAnswerRow> answers) {}

    private static UUID parseIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            throw validation("Idempotency-Key header must be a UUID.");
        }
        String trimmed = raw.trim();
        if (!UUID_PATTERN.matcher(trimmed).matches()) {
            throw validation("Idempotency-Key header must be a UUID.");
        }
        return UUID.fromString(trimmed.toLowerCase(Locale.ROOT));
    }

    private static void validateStartRequest(StartAttemptRequest request) {
        if (request == null || request.source() == null || request.source().type() == null) {
            throw validation("source.type is required.");
        }
        String mode =
                request.mode() == null || request.mode().isBlank() ? "PRACTICE" : request.mode();
        if (!"PRACTICE".equals(mode) && !"EXAM".equals(mode)) {
            throw validation("Mode must be PRACTICE or EXAM.");
        }
        SourceRequest src = request.source();
        if ("EXAM".equals(mode) && !"PRACTICE_SET".equals(src.type())) {
            throw validation("EXAM mode is only allowed for PRACTICE_SET.");
        }
        if (src.partNumbers() != null) {
            if (!"PRACTICE_SET".equals(src.type()) || !"PRACTICE".equals(mode)) {
                throw validation("partNumbers is only allowed for PRACTICE_SET in PRACTICE mode.");
            }
            List<Integer> parts = src.partNumbers();
            if (parts.isEmpty() || parts.size() > 7) {
                throw validation("partNumbers must contain 1 to 7 parts.");
            }
            for (Integer part : parts) {
                if (part == null || part < 1 || part > 7) {
                    throw validation("Each partNumber must be between 1 and 7.");
                }
            }
            if (Set.copyOf(parts).size() != parts.size()) {
                throw validation("partNumbers must not contain duplicates.");
            }
        }
        if (request.timeLimitSeconds() != null) {
            if ("EXAM".equals(mode)) {
                throw validation("timeLimitSeconds cannot be specified in EXAM mode.");
            }
            if (request.timeLimitSeconds() < 60 || request.timeLimitSeconds() > 14400) {
                throw validation("timeLimitSeconds must be between 60 and 14400.");
            }
        }
        Integer count = request.questionCount();
        if (!"MISTAKES".equals(src.type()) && src.mistakeIds() != null)
            throw validation("mistakeIds are only allowed for MISTAKES.");
        switch (src.type()) {
            case "MISTAKES" -> {
                if (src.practiceSetId() != null
                        || src.topicId() != null
                        || src.topicIds() != null
                        || count != null) throw validation("MISTAKES takes mistakeIds only.");
                var ids = src.mistakeIds();
                if (ids == null
                        || ids.isEmpty()
                        || ids.size() > 100
                        || ids.stream().anyMatch(Objects::isNull)
                        || ids.stream().distinct().count() != ids.size())
                    throw validation("mistakeIds must contain 1 to 100 distinct UUIDs.");
            }
            case "PRACTICE_SET" -> {
                if (src.practiceSetId() == null) {
                    throw validation("source.practiceSetId is required for PRACTICE_SET.");
                }
                if (src.topicId() != null || src.topicIds() != null) {
                    throw validation("topicId and topicIds are forbidden for PRACTICE_SET.");
                }
                if (count != null && count < MIN_QUESTION_COUNT) {
                    throw validation("questionCount must be positive.");
                }
            }
            case "GRAMMAR_TOPIC" -> {
                if (src.topicId() == null) {
                    throw validation("source.topicId is required for GRAMMAR_TOPIC.");
                }
                if (src.practiceSetId() != null || src.topicIds() != null) {
                    throw validation("practiceSetId and topicIds are forbidden for GRAMMAR_TOPIC.");
                }
                validateQuestionCount(count);
            }
            case "MIXED_GRAMMAR" -> {
                if (src.practiceSetId() != null || src.topicId() != null) {
                    throw validation("practiceSetId and topicId are forbidden for MIXED_GRAMMAR.");
                }
                List<UUID> topicIds = src.topicIds();
                if (topicIds == null
                        || topicIds.size() < MIN_MIXED_TOPICS
                        || topicIds.size() > MAX_MIXED_TOPICS) {
                    throw validation("source.topicIds must contain 2 to 10 topic IDs.");
                }
                Set<UUID> seen = new HashSet<>();
                for (UUID id : topicIds) {
                    if (id == null || !seen.add(id)) {
                        throw validation("source.topicIds must contain distinct non-null UUIDs.");
                    }
                }
                validateQuestionCount(count);
            }
            default -> throw validation("Unsupported source.type.");
        }
    }

    private static void validateQuestionCount(Integer count) {
        if (count == null || count < MIN_QUESTION_COUNT || count > MAX_QUESTION_COUNT) {
            throw validation("questionCount must be between 1 and 100.");
        }
    }

    private static SealRequest toSealRequest(
            UUID userId, SourceRequest src, Integer questionCount) {
        return switch (src.type()) {
            case "PRACTICE_SET" ->
                    new PracticeSetSeal(
                            src.practiceSetId(), userId, questionCount, src.partNumbers());
            case "GRAMMAR_TOPIC" -> new TopicSeal(List.of(src.topicId()), questionCount);
            case "MIXED_GRAMMAR" -> new TopicSeal(src.topicIds(), questionCount);
            default -> throw validation("Unsupported source.type.");
        };
    }

    static boolean isAttemptsC2Violation(DataIntegrityViolationException ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
                String name = cve.getConstraintName();
                int dot = name.lastIndexOf('.');
                if (dot >= 0) {
                    name = name.substring(dot + 1);
                }
                return "attempts_c2".equalsIgnoreCase(name);
            }
        }
        Throwable specific = NestedExceptionUtils.getMostSpecificCause(ex);
        String msg = specific.getMessage();
        if (msg != null && ATTEMPTS_C2_PATTERN.matcher(msg).find()) {
            return true;
        }
        String top = ex.getMessage();
        return top != null && ATTEMPTS_C2_PATTERN.matcher(top).find();
    }

    private static BusinessException validation(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    // PostgreSQL timestamptz stores microsecond precision only.
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
