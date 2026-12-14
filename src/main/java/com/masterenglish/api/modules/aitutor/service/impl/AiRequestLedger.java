package com.masterenglish.api.modules.aitutor.service.impl;

import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.common.error.*;
import com.masterenglish.api.common.events.AiTutorEvents;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.modules.aitutor.dto.request.ExplainQuestionRequest;
import com.masterenglish.api.modules.aitutor.dto.response.TutorStatusResponse;
import com.masterenglish.api.modules.aitutor.entity.*;
import com.masterenglish.api.modules.aitutor.repository.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@lombok.extern.slf4j.Slf4j
public class AiRequestLedger {
    private final TutorQuotaRepository policies;
    private final TutorCallRepository calls;
    private final AiTutorEvents flags;
    private final ContentEvents content;
    private final TutorBudget budget;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final AiGeneration provider;
    private final Clock clock;

    record Reservation(UUID id, boolean owner) {}

    @Transactional
    public Reservation reserve(
            UUID id,
            UUID user,
            UUID key,
            ExplainQuestionRequest req,
            String hash,
            String contextHash) {
        var policy = policies.lockPolicy();
        var existing = calls.findByUserIdAndIdempotencyKey(user, key);
        if (existing.isPresent()) {
            var call = existing.get();
            if (!call.getRequestHash().equals(hash)) throw problem(ErrorCode.IDEMPOTENCY_CONFLICT);
            reconcile(call, clock.instant());
            return new Reservation(call.getId(), false);
        }
        checkEnabled(true);
        Instant now = clock.instant();
        for (var old : calls.expired(now)) reconcile(old, now);
        calls.flush();
        var call =
                new TutorCall(
                        id,
                        user,
                        req.attemptId(),
                        req.snapshotId(),
                        key,
                        hash,
                        contextHash,
                        req.intent().name(),
                        req.language(),
                        now,
                        now.plusSeconds(30),
                        budget.input,
                        budget.output,
                        budget.inputPrice,
                        budget.outputPrice,
                        budget.version,
                        policy.getVersion());
        var p = policy.policy();
        if (!fits(
                        call.getUsageDay(),
                        null,
                        p.globalDailyRequests(),
                        p.globalDailyTokens(),
                        p.globalDailyCostMicros(),
                        call)
                || !fits(
                        call.getUsageDay(),
                        user,
                        p.userDailyRequests(),
                        p.userDailyTokens(),
                        p.userDailyCostMicros(),
                        call)
                || calls.concurrent(user, true) >= p.globalConcurrency()
                || calls.concurrent(user, false) >= p.userConcurrency())
            throw problem(ErrorCode.AI_QUOTA_EXCEEDED);
        calls.save(call);
        return new Reservation(call.getId(), true);
    }

    private boolean fits(
            LocalDate day, UUID user, long requests, long tokens, long cost, TutorCall c) {
        var usage = calls.usage(day, user).orElse(null);
        return requests > (usage == null ? 0 : usage.getRequests())
                && tokens - (usage == null ? 0 : usage.getTokens())
                        >= (long) c.getReservedInput() + c.getReservedOutput()
                && cost - (usage == null ? 0 : usage.getCost()) >= c.getReservedCostMicros();
    }

    private boolean enabled(boolean lock) {
        return budget.enabled && provider.available() && flags.enabled(lock);
    }

    private void checkEnabled(boolean lock) {
        if (!budget.enabled || !flags.enabled(lock)) throw problem(ErrorCode.AI_DISABLED);
        if (!provider.available()) throw problem(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }

    public void requireAvailable() {
        checkEnabled(false);
    }

    @Transactional
    public boolean start(UUID id, List<UUID> revisionIds) {
        var policy = policies.lockPolicy().policy();
        var call = calls.findById(id).orElseThrow();
        Instant now = clock.instant();
        reconcile(call, now);
        if (!"RESERVED".equals(call.getStatus())) return false;
        checkEnabled(true);
        if (revisionIds.isEmpty() || !content.isTutorProcessingAllowed(revisionIds, true)) {
            throw problem(ErrorCode.AI_CONTENT_NOT_ALLOWED);
        }
        if (overBudget(
                        call.getUsageDay(),
                        null,
                        policy.globalDailyTokens(),
                        policy.globalDailyCostMicros())
                || overBudget(
                        call.getUsageDay(),
                        call.getUserId(),
                        policy.userDailyTokens(),
                        policy.userDailyCostMicros())) {
            throw problem(ErrorCode.AI_QUOTA_EXCEEDED);
        }
        call.start(now, now.plusSeconds(120));
        return true;
    }

    private boolean overBudget(LocalDate day, UUID user, long tokens, long cost) {
        return calls.usage(day, user)
                .map(usage -> usage.getTokens() > tokens || usage.getCost() > cost)
                .orElse(false);
    }

    @Transactional
    public void finish(UUID id, AiGeneration.Result result, String error, boolean uncertain) {
        policies.lockPolicy();
        var call = calls.findById(id).orElseThrow();
        if (!call.active()) return;
        if (result != null) {
            call.recordMetadata(result.providerRequestId(), result.finishReason());
            if (result.inputTokens() > call.getReservedInput()
                    || result.outputTokens() > call.getReservedOutput()) {
                log.warn(
                        "AI provider usage exceeded reservation (input={}, output={}, reservedInput={}, reservedOutput={})",
                        result.inputTokens(),
                        result.outputTokens(),
                        call.getReservedInput(),
                        call.getReservedOutput());
            }
        }
        if (result == null) call.fail(error, uncertain, clock.instant());
        else if (error != null)
            call.rejectOutput(
                    error,
                    result.provider(),
                    result.model(),
                    result.promptVersion(),
                    result.inputTokens(),
                    result.outputTokens(),
                    clock.instant());
        else
            call.succeed(
                    result.answer().toString(),
                    result.provider(),
                    result.model(),
                    result.promptVersion(),
                    result.inputTokens(),
                    result.outputTokens(),
                    clock.instant());
    }

    @Transactional
    public TutorCall owned(UUID user, UUID id) {
        var call =
                calls.findByIdAndUserId(id, user)
                        .orElseThrow(() -> problem(ErrorCode.RESOURCE_NOT_FOUND));
        Instant now = clock.instant();
        if (call.active() && !call.getLeaseUntil().isAfter(now)) {
            policies.lockPolicy();
            calls.expireActiveLease(id, user, now);
            call =
                    calls.findByIdAndUserId(id, user)
                            .orElseThrow(() -> problem(ErrorCode.RESOURCE_NOT_FOUND));
        }
        return call;
    }

    private void reconcile(TutorCall call, Instant now) {
        if (call.active() && !call.getLeaseUntil().isAfter(now))
            call.fail("AI_PROVIDER_UNAVAILABLE", "PROCESSING".equals(call.getStatus()), now);
    }

    @Transactional(readOnly = true)
    public TutorStatusResponse status(UUID user) {
        var p = policies.findById(1).orElseThrow();
        var day = LocalDate.now(clock);
        long remaining =
                Math.min(
                        remaining(
                                day,
                                user,
                                p.getUserDailyRequests(),
                                p.getUserDailyTokens(),
                                p.getUserDailyCostMicros()),
                        remaining(
                                day,
                                null,
                                p.getGlobalDailyRequests(),
                                p.getGlobalDailyTokens(),
                                p.getGlobalDailyCostMicros()));
        return new TutorStatusResponse(enabled(false), remaining, p.getUserDailyRequests());
    }

    private long remaining(LocalDate day, UUID user, long requests, long tokens, long micros) {
        if (!budget.budgetConfigured) return 0;
        var usage = calls.usage(day, user).orElse(null);
        long requestRoom = requests - (usage == null ? 0 : usage.getRequests());
        long tokenRoom = tokens - (usage == null ? 0 : usage.getTokens());
        long costRoom = micros - (usage == null ? 0 : usage.getCost());
        long cost =
                TutorCall.estimatedCost(
                        budget.input, budget.output, budget.inputPrice, budget.outputPrice);
        long allowed = Math.min(requestRoom, tokenRoom / ((long) budget.input + budget.output));
        return Math.max(0, cost == 0 ? allowed : Math.min(allowed, costRoom / cost));
    }

    @Transactional
    @EventListener
    public void policy(AiTutorEvents.PolicyQuery query) {
        if (query.update() == null) {
            query.reply().complete(policies.findById(1).orElseThrow().policy());
            return;
        }
        if (!query.update().valid()) throw problem(ErrorCode.VALIDATION_ERROR);
        var p = policies.lockPolicy();
        var before = p.policy();
        p.update(query.update(), query.actor(), clock.instant());
        content.recordAuditLog(
                query.actor(),
                "UPDATE_AI_QUOTA",
                "AI_POLICY",
                null,
                json.valueToTree(
                                Map.of(
                                        "version",
                                        p.getVersion(),
                                        "before",
                                        before,
                                        "after",
                                        p.policy()))
                        .toString(),
                "Cập nhật hạn mức AI");
        query.reply().complete(p.policy());
    }

    @Transactional(readOnly = true)
    @EventListener
    public void configuration(AiTutorEvents.ConfigurationQuery query) {
        query.reply()
                .complete(
                        new AiTutorEvents.Configuration(
                                budget.masterEnabled,
                                provider.available(),
                                budget.budgetConfigured,
                                flags.enabled(false)));
    }

    @Transactional(readOnly = true)
    @EventListener
    public void metrics(AiTutorEvents.MetricsQuery query) {
        var day = LocalDate.now(clock);
        var usage = calls.usage(day, null);
        long limit = policies.findById(1).orElseThrow().getGlobalDailyTokens();
        int hours =
                (int)
                        Math.ceil(
                                Duration.between(
                                                        clock.instant(),
                                                        day.plusDays(1)
                                                                .atStartOfDay(ZoneOffset.UTC))
                                                .toSeconds()
                                        / 3600.0);
        query.reply()
                .complete(
                        usage.map(
                                        u ->
                                                List.of(
                                                        new AiTutorEvents.Metric(
                                                                "Tổng hệ thống",
                                                                "Mọi model",
                                                                u.getTokens(),
                                                                limit,
                                                                hours)))
                                .orElse(List.of()));
    }

    static BusinessException problem(ErrorCode code) {
        return new BusinessException(
                code,
                switch (code) {
                    case AI_DISABLED -> "AI Tutor đang tắt hoặc chưa được cấu hình.";
                    case AI_QUOTA_EXCEEDED -> "Đã đạt hạn mức AI Tutor.";
                    case AI_CONTENT_NOT_ALLOWED -> "Học liệu chưa được cấp quyền xử lý bằng AI.";
                    case RESOURCE_NOT_FOUND -> "Không tìm thấy yêu cầu.";
                    case IDEMPOTENCY_CONFLICT -> "Khóa yêu cầu đã dùng cho nội dung khác.";
                    default -> "Không thể xử lý yêu cầu AI Tutor.";
                });
    }
}
