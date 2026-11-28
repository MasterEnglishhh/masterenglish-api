package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import java.time.Clock;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Records wrong and unanswered questions of each submitted attempt (D13 MVP: OPEN only). */
@Component
public class MistakeRecordListener {

    /** Stored in event_publication.listener_id; renaming it orphans pending publications. */
    static final String LISTENER_ID = "learning.mistake-records";

    private static final Logger LOG = LoggerFactory.getLogger(MistakeRecordListener.class);

    private final MistakeRecordRepository mistakes;
    private final Clock clock;

    public MistakeRecordListener(MistakeRecordRepository mistakes, Clock clock) {
        this.mistakes = mistakes;
        this.clock = clock;
    }

    @ApplicationModuleListener(id = LISTENER_ID)
    public void on(ResultsEvents.AttemptSubmitted event) {
        UUID[] wrong =
                event.outcomes().stream()
                        .filter(outcome -> !outcome.correct())
                        .map(ResultsEvents.QuestionOutcome::questionId)
                        .distinct()
                        .toArray(UUID[]::new);
        int rows =
                mistakes.recordSubmittedAttempt(
                        event.attemptId(),
                        event.userId(),
                        event.effectiveFinishedAt(),
                        wrong,
                        clock.instant());
        LOG.debug("Attempt {} applied to {} mistake records.", event.attemptId(), rows);
    }
}
