package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeAnalyticsRequested;
import com.masterenglish.api.common.events.ResultsEvents.AdminPracticeSummaryRequested;
import com.masterenglish.api.common.events.ResultsEvents.GradedQuestionHistoryRequested;
import com.masterenglish.api.common.events.ResultsEvents.OwnedAttemptRequested;
import com.masterenglish.api.common.events.ResultsEvents.PracticeSummaryRequested;
import com.masterenglish.api.common.events.ResultsEvents.TutorContextRequested;
import com.masterenglish.api.modules.results.service.AttemptService;
import com.masterenglish.api.modules.results.service.AttemptStatisticsService;
import com.masterenglish.api.modules.results.service.GradedQuestionHistoryService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class ResultsEventHandler {

    private final AttemptService attempts;
    private final AttemptStatisticsService statistics;
    private final TutorContextService tutorContexts;
    private final GradedQuestionHistoryService history;

    ResultsEventHandler(
            AttemptService attempts,
            AttemptStatisticsService statistics,
            TutorContextService tutorContexts,
            GradedQuestionHistoryService history) {
        this.attempts = attempts;
        this.statistics = statistics;
        this.tutorContexts = tutorContexts;
        this.history = history;
    }

    @EventListener
    void on(GradedQuestionHistoryRequested event) {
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

    @EventListener
    void on(TutorContextRequested event) {
        event.reply()
                .complete(
                        tutorContexts.getTutorContext(
                                event.userId(), event.attemptId(), event.snapshotId()));
    }

    @EventListener
    void on(AdminPracticeAnalyticsRequested event) {
        event.reply().complete(statistics.getAdminPracticeAnalytics(event.days()));
    }

    @EventListener
    void on(AdminPracticeSummaryRequested event) {
        event.reply().complete(statistics.getAdminPracticeSummary());
    }
}
