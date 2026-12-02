package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.LearningEvents.DashboardMistakeRetryRequested;
import com.masterenglish.api.modules.learning.dto.request.MistakeQuery;
import com.masterenglish.api.modules.learning.dto.response.MistakeResponse;
import com.masterenglish.api.modules.learning.service.MistakeService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DashboardMistakeEventHandler {
    private final MistakeService mistakes;

    @EventListener
    void on(DashboardMistakeRetryRequested event) {
        event.reply()
                .complete(
                        mistakes
                                .list(
                                        event.userId(),
                                        new MistakeQuery("ACTIVE", null, null, null, 0, 10))
                                .items()
                                .stream()
                                .anyMatch(MistakeResponse::canPractice));
    }
}
