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

    @EventListener
    void on(com.masterenglish.api.common.events.PracticeEvents.MistakeAvailabilityRequested event) {
        event.reply().complete(selectionService.assessMistakeSources(event.questions()));
    }

    @EventListener
    void on(com.masterenglish.api.common.events.PracticeEvents.MistakeSealRequested event) {
        event.reply()
                .complete(
                        selectionService.prepareMistakeSeal(
                                event.requestId(), event.category(), event.questionIds()));
    }
}
