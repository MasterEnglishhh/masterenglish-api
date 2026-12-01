package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.error.*;
import com.masterenglish.api.common.events.LearningEvents.OwnedMistakeSource;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.learning.service.MistakeSourceService;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class MistakeSourceServiceImpl implements MistakeSourceService {
    private final MistakeRecordRepository mistakes;

    public MistakeSourceServiceImpl(MistakeRecordRepository mistakes) {
        this.mistakes = mistakes;
    }

    @Override
    @Transactional(readOnly = true)
    public List<OwnedMistakeSource> find(UUID userId, List<UUID> ids) {
        if (ids.isEmpty() || ids.size() > 100 || ids.stream().distinct().count() != ids.size())
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid mistake selection.");
        var rows = mistakes.findByUserIdAndIdIn(userId, ids);
        if (rows.size() != ids.size())
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Mistake not found.");
        return rows.stream()
                .map(m -> new OwnedMistakeSource(m.getId(), m.getQuestionId(), m.getCategory()))
                .toList();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID userId, UUID attemptId, List<UUID> ids) {
        if (ids.isEmpty() || ids.size() > 100 || ids.stream().distinct().count() != ids.size())
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid mistake selection.");
        if (mistakes.linkAttempt(userId, attemptId, ids) != ids.size())
            throw new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, "Mistake not found.");
    }
}
