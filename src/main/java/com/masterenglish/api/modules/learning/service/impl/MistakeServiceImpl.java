package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.common.pagination.PageRequestUtils;
import com.masterenglish.api.modules.learning.dto.request.MistakeQuery;
import com.masterenglish.api.modules.learning.dto.response.MistakeResponse;
import com.masterenglish.api.modules.learning.repository.MistakeRecordRepository;
import com.masterenglish.api.modules.learning.service.MistakeService;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MistakeServiceImpl implements MistakeService {
    private final MistakeRecordRepository mistakes;
    private final PracticeEvents practice;

    public MistakeServiceImpl(MistakeRecordRepository mistakes, PracticeEvents practice) {
        this.mistakes = mistakes;
        this.practice = practice;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<MistakeResponse> list(UUID userId, MistakeQuery q) {
        String status =
                normalize(
                        q.status(),
                        "ACTIVE",
                        Set.of("ACTIVE", "ALL", "OPEN", "IMPROVING", "RESOLVED"));
        String category = normalize(q.category(), "", Set.of("GRAMMAR", "VOCABULARY", "TOEIC"));
        if (q.partNumber() != null) {
            if (q.partNumber() < 1
                    || q.partNumber() > 7
                    || (!category.isEmpty() && !"TOEIC".equals(category))) throw invalid();
            category = "TOEIC";
        }
        var page =
                mistakes.search(
                        userId,
                        status,
                        category,
                        q.partNumber() == null ? 0 : q.partNumber(),
                        q.topicId() != null,
                        q.topicId() == null ? new UUID(0, 0) : q.topicId(),
                        PageRequestUtils.of(q.page(), q.size()));
        var availability =
                practice.assessMistakeSources(
                        page.getContent().stream()
                                .map(
                                        m ->
                                                new PracticeEvents.MistakeQuestionRef(
                                                        m.getQuestionId(), m.getCategory()))
                                .toList());
        return PageResponse.from(
                page,
                m -> {
                    var a =
                            availability.getOrDefault(
                                    m.getQuestionId(),
                                    new PracticeEvents.MistakeAvailability(
                                            false, "SOURCE_UNAVAILABLE"));
                    return new MistakeResponse(
                            m.getId(),
                            m.getQuestionId(),
                            m.getCategory(),
                            m.getPartNumber() == null ? null : m.getPartNumber().intValue(),
                            Arrays.asList(m.getTopicIds()),
                            m.getDisplayNumber(),
                            m.getQuestionPrompt(),
                            m.getStatus(),
                            m.getWrongCount(),
                            m.getConsecutiveCorrectCount(),
                            m.getSourceAttemptId(),
                            m.getSourceSnapshotId(),
                            m.getLastWrongAt(),
                            m.getLastEvaluatedAt(),
                            m.getResolvedAt(),
                            a.canPractice(),
                            a.unavailableReason());
                });
    }

    private static String normalize(String raw, String fallback, Set<String> values) {
        if (raw == null || raw.isBlank()) return fallback;
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (!values.contains(value)) throw invalid();
        return value;
    }

    private static BusinessException invalid() {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid mistake filter.");
    }
}
