package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.ResultsEvents;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import java.time.Clock;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class MistakeProjectionService {
    private final IdentityEvents identity;
    private final ResultsEvents results;
    private final MistakeRecordRepository mistakes;
    private final JsonMapper mapper;
    private final Clock clock;

    public MistakeProjectionService(
            IdentityEvents identity,
            ResultsEvents results,
            MistakeRecordRepository mistakes,
            JsonMapper mapper,
            Clock clock) {
        this.identity = identity;
        this.results = results;
        this.mistakes = mistakes;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional
    public int apply(ResultsEvents.AttemptSubmitted event) {
        identity.verifyAndLockUser(event.userId());
        if (mistakes.claim(event.attemptId(), event.userId(), clock.instant()) == 0) return 0;
        List<MistakeProjection.ProjectedMistake> projection =
                MistakeProjection.fold(
                        results.findGradedQuestionHistory(
                                event.userId(),
                                event.outcomes().stream()
                                        .map(ResultsEvents.QuestionOutcome::questionId)
                                        .distinct()
                                        .toList()));
        if (!projection.isEmpty())
            return mistakes.applyProjections(
                    event.userId(),
                    event.attemptId(),
                    mapper.writeValueAsString(projection),
                    clock.instant());
        return 0;
    }
}
