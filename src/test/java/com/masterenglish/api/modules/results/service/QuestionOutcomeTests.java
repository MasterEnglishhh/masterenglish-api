package com.masterenglish.api.modules.results.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.common.events.ResultsEvents.QuestionOutcome;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class QuestionOutcomeTests {

    @Test
    void unansweredCannotBeCorrect() {
        UUID questionId = UUID.randomUUID();
        assertThatThrownBy(() -> new QuestionOutcome(questionId, 1, true, true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unanswered");

        QuestionOutcome valid = new QuestionOutcome(questionId, null, false, true);
        List<QuestionOutcome> mutable = new ArrayList<>();
        mutable.add(valid);
        AttemptSubmitted event =
                new AttemptSubmitted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "GRAMMAR",
                        "GRAMMAR_TOPIC",
                        "MANUAL",
                        Instant.now(),
                        Instant.now(),
                        mutable);
        mutable.clear();
        assertThat(event.outcomes()).containsExactly(valid);
    }
}
