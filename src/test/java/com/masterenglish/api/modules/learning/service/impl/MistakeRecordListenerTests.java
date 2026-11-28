package com.masterenglish.api.modules.learning.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.common.events.ResultsEvents.QuestionOutcome;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.modulith.events.ApplicationModuleListener;

class MistakeRecordListenerTests {

    private static final Instant NOW = Instant.parse("2026-11-26T04:00:00Z");
    private static final Instant FINISHED = Instant.parse("2026-11-26T03:15:42.120Z");

    private final MistakeRecordRepository repository = mock(MistakeRecordRepository.class);
    private final MistakeRecordListener listener =
            new MistakeRecordListener(repository, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void passesOnlyWrongAndUnanswered() {
        UUID right = UUID.randomUUID();
        UUID wrong = UUID.randomUUID();
        UUID blank = UUID.randomUUID();

        listener.on(
                event(
                        outcome(right, true, false),
                        outcome(wrong, false, false),
                        outcome(blank, false, true)));

        assertThat(capturedQuestionIds()).containsExactly(wrong, blank);
    }

    @Test
    void deduplicatesQuestionIds() {
        UUID wrong = UUID.randomUUID();

        listener.on(event(outcome(wrong, false, false), outcome(wrong, false, false)));

        assertThat(capturedQuestionIds()).containsExactly(wrong);
    }

    @Test
    void usesEffectiveFinishedAtAndClock() {
        AttemptSubmitted event = event(outcome(UUID.randomUUID(), false, false));

        listener.on(event);

        verify(repository)
                .recordSubmittedAttempt(
                        eq(event.attemptId()), eq(event.userId()), eq(FINISHED), any(), eq(NOW));
    }

    @Test
    void listenerIdIsStable() throws Exception {
        ApplicationModuleListener annotation =
                MistakeRecordListener.class
                        .getMethod("on", AttemptSubmitted.class)
                        .getAnnotation(ApplicationModuleListener.class);

        assertThat(annotation.id()).isEqualTo("learning.mistake-records");
    }

    private UUID[] capturedQuestionIds() {
        ArgumentCaptor<UUID[]> ids = ArgumentCaptor.forClass(UUID[].class);
        verify(repository).recordSubmittedAttempt(any(), any(), any(), ids.capture(), any());
        return ids.getValue();
    }

    private static QuestionOutcome outcome(UUID questionId, boolean correct, boolean unanswered) {
        return new QuestionOutcome(questionId, 5, correct, unanswered);
    }

    private static AttemptSubmitted event(QuestionOutcome... outcomes) {
        return new AttemptSubmitted(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TOEIC",
                "PRACTICE_SET",
                "MANUAL",
                FINISHED.plusSeconds(1),
                FINISHED,
                List.of(outcomes));
    }
}
