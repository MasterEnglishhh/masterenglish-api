package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.LearningEvents.*;
import com.masterenglish.api.modules.learning.service.MistakeSourceService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class MistakeSourceEventHandler {
    private final MistakeSourceService sources;

    MistakeSourceEventHandler(MistakeSourceService sources) {
        this.sources = sources;
    }

    @EventListener
    void on(OwnedMistakeSourcesRequested event) {
        event.reply().complete(sources.find(event.userId(), event.mistakeIds()));
    }

    @EventListener
    void on(MistakeAttemptRequested event) {
        sources.record(event.userId(), event.attemptId(), event.mistakeIds());
        event.reply().complete(null);
    }
}
