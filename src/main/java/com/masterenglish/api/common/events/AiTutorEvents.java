package com.masterenglish.api.common.events;

import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class AiTutorEvents {
    private final ModuleEvents events;

    public AiTutorEvents(ModuleEvents events) {
        this.events = events;
    }

    public record Resource(UUID id, String title) {}

    public record Policy(
            Long userDailyRequests,
            Long globalDailyRequests,
            Long userDailyTokens,
            Long globalDailyTokens,
            Long userDailyCostMicros,
            Long globalDailyCostMicros,
            Long userConcurrency,
            Long globalConcurrency) {
        public boolean valid() {
            return java.util.stream.Stream.of(
                            userDailyRequests,
                            globalDailyRequests,
                            userDailyTokens,
                            globalDailyTokens,
                            userDailyCostMicros,
                            globalDailyCostMicros,
                            userConcurrency,
                            globalConcurrency)
                    .allMatch(v -> v != null && v >= 0 && v <= 1_000_000_000_000L);
        }
    }

    public record Metric(String provider, String model, long tokens, long limit, int resetHours) {}

    public record Configuration(
            boolean masterEnabled,
            boolean providerAvailable,
            boolean budgetConfigured,
            boolean flagEnabled) {}

    public record ConfigurationQuery(EventReply<Configuration> reply) {}

    public Configuration configuration() {
        return events.request(ConfigurationQuery::new);
    }

    public record FlagQuery(boolean lock, EventReply<Boolean> reply) {}

    public record MetricsQuery(EventReply<List<Metric>> reply) {}

    public record PolicyQuery(Policy update, UUID actor, EventReply<Policy> reply) {}

    public boolean enabled(boolean lock) {
        return events.request(r -> new FlagQuery(lock, r));
    }

    public List<Metric> metrics() {
        return events.request(MetricsQuery::new);
    }

    public Policy policy(Policy update, UUID actor) {
        return events.request(r -> new PolicyQuery(update, actor, r));
    }
}
