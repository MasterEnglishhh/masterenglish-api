package com.masterenglish.api.modules.practice.service.impl;

import com.masterenglish.api.common.events.PracticeEvents.SealRequested;
import com.masterenglish.api.modules.practice.service.QuestionSelectionService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class PracticeEventHandler {

    private final QuestionSelectionService selectionService;

    PracticeEventHandler(QuestionSelectionService selectionService) {
        this.selectionService = selectionService;
    }

    @EventListener
    void on(SealRequested event) {
        event.reply().complete(selectionService.prepareSeal(event.requestId(), event.request()));
    }
}
