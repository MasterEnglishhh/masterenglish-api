package com.masterenglish.api.modules.aitutor.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.common.error.*;
import com.masterenglish.api.common.events.*;
import com.masterenglish.api.common.events.ResultsEvents.TutorQuestionContext;
import com.masterenglish.api.modules.aitutor.dto.request.*;
import com.masterenglish.api.modules.aitutor.dto.response.*;
import com.masterenglish.api.modules.aitutor.entity.TutorCall;
import com.masterenglish.api.modules.aitutor.repository.TutorCallRepository;
import com.masterenglish.api.modules.aitutor.service.AiTutorService;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class AiTutorServiceImpl implements AiTutorService {
    private final AiRequestLedger ledger;
    private final ResultsEvents results;
    private final ContentEvents content;
    private final GrammarEvents grammar;
    private final VocabularyEvents vocabulary;
    private final AiGeneration provider;
    private final AiPromptBuilder prompts;
    private final AiOutputValidator validator;
    private final TutorCallRepository calls;
    private final ObjectMapper json;
    private final Semaphore admissions;

    public AiTutorServiceImpl(
            AiRequestLedger ledger,
            ResultsEvents results,
            ContentEvents content,
            GrammarEvents grammar,
            VocabularyEvents vocabulary,
            AiGeneration provider,
            TutorCallRepository calls,
            ObjectMapper json,
            TutorBudget budget,
            AiPromptBuilder prompts,
            AiOutputValidator validator) {
        this.prompts = prompts;
        this.validator = validator;
        this.ledger = ledger;
        this.results = results;
        this.content = content;
        this.grammar = grammar;
        this.vocabulary = vocabulary;
        this.provider = provider;
        this.calls = calls;
        this.json = json;
        admissions = new Semaphore(Math.max(1, budget.admission));
    }

    public TutorStatusResponse status(UUID user) {
        return ledger.status(user);
    }

    private TutorQuestionContext authorized(UUID user, UUID attempt, UUID snapshot) {
        return authorized(user, attempt, snapshot, false);
    }

    private TutorQuestionContext authorized(UUID user, UUID attempt, UUID snapshot, boolean lock) {
        var ctx = results.getTutorContext(user, attempt, snapshot);
        if (ctx.sourceRevisionIds().isEmpty()
                || !content.isTutorProcessingAllowed(ctx.sourceRevisionIds(), lock))
            throw AiRequestLedger.problem(ErrorCode.AI_CONTENT_NOT_ALLOWED);
        if (!ctx.providerContext().hasNonNull("correctOptionLabel")) {
            throw AiRequestLedger.problem(ErrorCode.AI_CONTEXT_UNAVAILABLE);
        }
        return ctx;
    }

    @Transactional(propagation = Propagation.NEVER)
    public TutorResultResponse explain(UUID user, UUID key, ExplainQuestionRequest req) {
        if (!admissions.tryAcquire()) throw AiRequestLedger.problem(ErrorCode.AI_QUOTA_EXCEEDED);
        try {
            String requestHash =
                    hash(
                            req.attemptId()
                                    + "/"
                                    + req.snapshotId()
                                    + "/"
                                    + req.intent().name()
                                    + "/"
                                    + req.language());
            // Replay must detect changed payloads even when the replacement snapshot is
            // inaccessible.
            var previous = calls.findByUserIdAndIdempotencyKey(user, key);
            if (previous.isPresent()) {
                if (!previous.get().getRequestHash().equals(requestHash))
                    throw AiRequestLedger.problem(ErrorCode.IDEMPOTENCY_CONFLICT);
                return read(user, previous.get().getId());
            }
            var ctx = authorized(user, req.attemptId(), req.snapshotId());
            ledger.requireAvailable();
            UUID requestId = UUID.randomUUID();
            JsonNode prompt;
            AiGeneration.Prepared prepared;
            try {
                prompt = prompts.build(ctx.providerContext(), req.intent().name(), req.language());
                prepared = provider.prepare(prompt, req.intent().name(), requestId);
            } catch (AiGeneration.Failure failure) {
                throw AiRequestLedger.problem(ErrorCode.valueOf(failure.code()));
            }
            var reservation =
                    ledger.reserve(
                            requestId,
                            user,
                            key,
                            req,
                            requestHash,
                            hash(prompt.path("trustedContext").toString()));
            if (reservation.owner()) {
                boolean started;
                try {
                    started = ledger.start(reservation.id(), ctx.sourceRevisionIds());
                } catch (BusinessException e) {
                    ledger.finish(reservation.id(), null, e.getErrorCode().name(), false);
                    throw e;
                }
                if (started) execute(reservation.id(), prompt.path("trustedContext"), prepared);
            }
            return read(user, reservation.id());
        } finally {
            admissions.release();
        }
    }

    private void execute(UUID id, JsonNode context, AiGeneration.Prepared prepared) {
        AiGeneration.Result generated;
        try {
            generated = prepared.send();
        } catch (AiGeneration.Failure failure) {
            ledger.finish(id, failure.measuredUsage(), failure.code(), failure.uncertain());
            return;
        } catch (RuntimeException failure) {
            ledger.finish(id, null, "AI_PROVIDER_UNAVAILABLE", true);
            return;
        }
        try {
            var answer = validator.validate(generated.answer(), context);
            generated =
                    new AiGeneration.Result(
                            answer,
                            generated.provider(),
                            generated.model(),
                            generated.promptVersion(),
                            generated.inputTokens(),
                            generated.outputTokens(),
                            generated.providerRequestId(),
                            generated.finishReason());
        } catch (AiGeneration.Failure invalid) {
            ledger.finish(id, generated, "AI_INVALID_OUTPUT", false);
            return;
        }
        ledger.finish(id, generated, null, false);
    }

    public TutorResultResponse read(UUID user, UUID id) {
        var call = ledger.owned(user, id);
        var ctx = authorized(user, call.getAttemptId(), call.getSnapshotId());
        if (!"SUCCEEDED".equals(call.getStatus()))
            return new TutorResultResponse(
                    id, call.getStatus(), null, call.getErrorCode(), List.of(), List.of());
        try {
            var answer = json.readValue(call.getResponseJson(), Map.class);
            return new TutorResultResponse(
                    id,
                    call.getStatus(),
                    answer,
                    null,
                    grammar.findAiTutorLessons(ctx.topicIds()),
                    vocabulary.findAiTutorDecks(ctx.wordSenseIds()));
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw AiRequestLedger.problem(ErrorCode.AI_INVALID_OUTPUT);
        }
    }

    @Transactional
    public void feedback(UUID user, TutorFeedbackRequest req) {
        TutorCall call = ledger.owned(user, req.requestId());
        authorized(user, call.getAttemptId(), call.getSnapshotId(), true);
        if (!"SUCCEEDED".equals(call.getStatus()))
            throw AiRequestLedger.problem(ErrorCode.CONFLICT);
        calls.feedback(call.getId(), user, req.helpful());
    }

    private static String hash(String value) {
        try {
            return HexFormat.of()
                    .formatHex(
                            MessageDigest.getInstance("SHA-256")
                                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
