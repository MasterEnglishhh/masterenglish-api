package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.events.ResultsEvents.OwnedAttemptRequested;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryRequested;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.AttemptStatisticsService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class ResultsEventHandler {

    private final AttemptService attempts;
    private final AttemptStatisticsService statistics;
    private final com.masterenglish.api.modules.results.service.GradedQuestionHistoryService
            history;

    ResultsEventHandler(
            AttemptService attempts,
            AttemptStatisticsService statistics,
            com.masterenglish.api.modules.results.service.GradedQuestionHistoryService history) {
        this.attempts = attempts;
        this.statistics = statistics;
        this.history = history;
    }

    @EventListener
    void on(
            com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistoryRequested
                    event) {
        event.reply().complete(history.find(event.userId(), event.questionIds()));
    }

    @EventListener
    void on(OwnedAttemptRequested event) {
        event.reply().complete(attempts.existsOwnedAttempt(event.userId(), event.attemptId()));
    }

    @EventListener
    void on(PracticeSummaryRequested event) {
        event.reply()
                .complete(
                        statistics.getPracticeSummary(
                                event.userId(), event.weaknessSince(), event.timezone()));
    }
}
