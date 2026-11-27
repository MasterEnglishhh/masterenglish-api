package com.masterenglish.api.modules.practice.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.GrammarEvents;
import com.masterenglish.api.modules.practice.dto.response.ExerciseSummaryResponse;
import com.masterenglish.api.modules.practice.repository.QuestionRepository;
import com.masterenglish.api.modules.practice.service.PracticeService;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PracticeServiceImpl implements PracticeService {

    private final GrammarEvents grammar;
    private final QuestionRepository questions;

    public PracticeServiceImpl(GrammarEvents grammar, QuestionRepository questions) {
        this.grammar = grammar;
        this.questions = questions;
    }

    @Override
    @Transactional(readOnly = true)
    public ExerciseSummaryResponse exercises(UUID topicId) {
        if (!grammar.isVisibleTopic(topicId)) {
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Grammar topic not found.");
        }
        return new ExerciseSummaryResponse(topicId, questions.countVisibleByTopicId(topicId));
    }
}
