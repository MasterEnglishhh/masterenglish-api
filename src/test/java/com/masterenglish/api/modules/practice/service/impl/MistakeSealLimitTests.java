package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.common.events.LearningEvents;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import java.util.*;
import org.junit.jupiter.api.Test;

class MistakeSealLimitTests {
    @Test
    void wholeGroupExpansionTo201StopsBeforeLockingOrWritingSnapshots() {
        var questions = mock(QuestionRepository.class);
        var rows = new ArrayList<QuestionRepository.MistakeSourceRow>();
        var selected = new ArrayList<UUID>();
        for (int group = 0; group < 67; group++) {
            UUID gid = UUID.randomUUID();
            for (int child = 0; child < 3; child++) {
                var row = mock(QuestionRepository.MistakeSourceRow.class);
                UUID qid = UUID.randomUUID();
                when(row.getQuestionId()).thenReturn(qid);
                when(row.getGroupId()).thenReturn(gid);
                when(row.getInCurrentGroup()).thenReturn(true);
                rows.add(row);
                if (child == 0) selected.add(qid);
            }
        }
        when(questions.findMistakeSources(selected)).thenReturn(rows);
        var service =
                new QuestionSelectionServiceImpl(
                        mock(PracticeSetRepository.class),
                        questions,
                        mock(ContentEvents.class),
                        mock(GrammarEvents.class),
                        mock(LearningEvents.class),
                        new ObjectMapper());
        var result = service.prepareMistakeSeal(UUID.randomUUID(), "TOEIC", selected);
        assertThat(result.expandedQuestionCount()).isEqualTo(201);
        assertThat(result.source()).isNull();
        verify(questions).findMistakeSources(selected);
        verifyNoMoreInteractions(questions);
    }
}
