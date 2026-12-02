package com.masterenglish.api.modules.aitutor.entity;

import jakarta.persistence.*;
import java.time.*;
import java.util.UUID;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "ai_requests")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TutorCall {
    @Id private UUID id;
    private UUID userId, attemptId, snapshotId, idempotencyKey;
    private String requestHash,
            contextHash,
            intent,
            language,
            status,
            provider,
            model,
            promptVersion,
            errorCode,
            priceVersion;
    private LocalDate usageDay;
    private Instant createdAt, startedAt, completedAt, leaseUntil;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private String responseJson;

    private int reservedInput, reservedOutput, inputTokens, outputTokens;
    private long reservedCostMicros, estimatedCostMicros, inputPrice, outputPrice, policyVersion;
    private Long latencyMs;
    private String providerRequestId, finishReason;

    public void recordMetadata(String requestId, String reason) {
        providerRequestId = requestId != null && requestId.length() <= 256 ? requestId : null;
        finishReason = reason != null && reason.length() <= 64 ? reason : null;
    }

    public TutorCall(
            UUID id,
            UUID user,
            UUID attempt,
            UUID snapshot,
            UUID key,
            String hash,
            String contextHash,
            String intent,
            String language,
            Instant now,
            Instant lease,
            int input,
            int output,
            long inputPrice,
            long outputPrice,
            String version,
            long policyVersion) {
        this.id = id;
        userId = user;
        attemptId = attempt;
        snapshotId = snapshot;
        idempotencyKey = key;
        requestHash = hash;
        this.contextHash = contextHash;
        this.intent = intent;
        this.language = language;
        createdAt = now;
        usageDay = LocalDate.ofInstant(now, ZoneOffset.UTC);
        leaseUntil = lease;
        status = "RESERVED";
        reservedInput = input;
        reservedOutput = output;
        this.inputPrice = inputPrice;
        this.outputPrice = outputPrice;
        priceVersion = version;
        this.policyVersion = policyVersion;
        reservedCostMicros = cost(input, output);
    }

    private long cost(int in, int out) {
        return estimatedCost(in, out, inputPrice, outputPrice);
    }

    public static long estimatedCost(int in, int out, long inputPrice, long outputPrice) {
        return java.math.BigDecimal.valueOf(inputPrice)
                .multiply(java.math.BigDecimal.valueOf(in))
                .add(
                        java.math.BigDecimal.valueOf(outputPrice)
                                .multiply(java.math.BigDecimal.valueOf(out)))
                .divide(java.math.BigDecimal.valueOf(1_000_000), 0, java.math.RoundingMode.CEILING)
                .longValueExact();
    }

    public void start(Instant now, Instant lease) {
        status = "PROCESSING";
        startedAt = now;
        leaseUntil = lease;
    }

    public boolean active() {
        return "RESERVED".equals(status) || "PROCESSING".equals(status);
    }

    public void succeed(
            String json,
            String provider,
            String model,
            String prompt,
            int in,
            int out,
            Instant now) {
        responseJson = json;
        this.provider = provider;
        this.model = model;
        promptVersion = prompt;
        inputTokens = in;
        outputTokens = out;
        estimatedCostMicros = cost(in, out);
        finish("SUCCEEDED", now);
    }

    public void rejectOutput(
            String error,
            String provider,
            String model,
            String prompt,
            int in,
            int out,
            Instant now) {
        this.provider = provider;
        this.model = model;
        this.promptVersion = prompt;
        this.inputTokens = in;
        this.outputTokens = out;
        this.estimatedCostMicros = cost(in, out);
        this.errorCode = error;
        finish("FAILED", now);
    }

    public void fail(String code, boolean uncertain, Instant now) {
        errorCode = code;
        if (uncertain) {
            inputTokens = reservedInput;
            outputTokens = reservedOutput;
            estimatedCostMicros = reservedCostMicros;
        }
        finish(uncertain ? "UNCERTAIN" : "FAILED", now);
    }

    private void finish(String state, Instant now) {
        status = state;
        completedAt = now;
        if (startedAt != null) latencyMs = Duration.between(startedAt, now).toMillis();
    }
}
