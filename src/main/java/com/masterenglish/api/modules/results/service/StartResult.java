package com.masterenglish.api.modules.results.service;

import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import java.util.Objects;

public interface StartResult {
    ActiveAttemptResponse attempt();

    boolean created();

    static StartResult of(ActiveAttemptResponse attempt, boolean created) {
        Objects.requireNonNull(attempt, "attempt");
        return new StartResult() {
            @Override
            public ActiveAttemptResponse attempt() {
                return attempt;
            }

            @Override
            public boolean created() {
                return created;
            }
        };
    }
}
