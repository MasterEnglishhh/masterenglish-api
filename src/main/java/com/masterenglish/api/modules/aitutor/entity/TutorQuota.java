package com.masterenglish.api.modules.aitutor.entity;

import com.masterenglish.api.common.events.AiTutorEvents.Policy;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;

@Entity
@Table(name = "ai_quota_policies")
@Getter
public class TutorQuota {
    @Id private Integer id;
    private long userDailyRequests;
    private long globalDailyRequests;
    private long userDailyTokens;
    private long globalDailyTokens;
    private long userDailyCostMicros;
    private long globalDailyCostMicros;
    private long userConcurrency;
    private long globalConcurrency;
    private long version;
    private UUID updatedBy;
    private Instant updatedAt;

    public Policy policy() {
        return new Policy(
                userDailyRequests,
                globalDailyRequests,
                userDailyTokens,
                globalDailyTokens,
                userDailyCostMicros,
                globalDailyCostMicros,
                userConcurrency,
                globalConcurrency);
    }

    public void update(Policy p, UUID actor, Instant now) {
        userDailyRequests = p.userDailyRequests();
        globalDailyRequests = p.globalDailyRequests();
        userDailyTokens = p.userDailyTokens();
        globalDailyTokens = p.globalDailyTokens();
        userDailyCostMicros = p.userDailyCostMicros();
        globalDailyCostMicros = p.globalDailyCostMicros();
        userConcurrency = p.userConcurrency();
        globalConcurrency = p.globalConcurrency();
        updatedBy = actor;
        updatedAt = now;
        version++;
    }
}
