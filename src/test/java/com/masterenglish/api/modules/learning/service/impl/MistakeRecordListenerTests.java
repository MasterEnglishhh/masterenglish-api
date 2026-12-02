package com.masterenglish.api.modules.learning.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

import com.masterenglish.api.common.events.ResultsEvents.AttemptSubmitted;
import com.masterenglish.api.common.events.ResultsEvents.QuestionOutcome;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.events.ApplicationModuleListener;

class MistakeRecordListenerTests {
    @Test
    void delegatesCorrectWrongAndUnansweredWithoutChangingTheEvent() {
        MistakeProjectionService projection = mock(MistakeProjectionService.class);
        AttemptSubmitted event =
                new AttemptSubmitted(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        "PRACTICE_SET",
                        "MANUAL",
                        Instant.now(),
                        Instant.now(),
                        List.of(
                                new QuestionOutcome(UUID.randomUUID(), 5, true, false),
                                new QuestionOutcome(UUID.randomUUID(), 5, false, false),
                                new QuestionOutcome(UUID.randomUUID(), 5, false, true)));
        new MistakeRecordListener(projection).on(event);
        verify(projection).apply(event);
    }

    @Test
    void listenerIdIsStable() throws Exception {
        assertThat(
                        MistakeRecordListener.class
                                .getMethod("on", AttemptSubmitted.class)
                                .getAnnotation(ApplicationModuleListener.class)
                                .id())
                .isEqualTo("learning.mistake-records");
    }
}
