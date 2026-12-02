package com.masterenglish.api.modules.learning.service.impl;

import com.masterenglish.api.common.events.ResultsEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Records wrong and unanswered questions of each submitted attempt (D13 MVP: OPEN only). */
@Component
public class MistakeRecordListener {

    /** Stored in event_publication.listener_id; renaming it orphans pending publications. */
    static final String LISTENER_ID = "learning.mistake-records";

    private static final Logger LOG = LoggerFactory.getLogger(MistakeRecordListener.class);

    private final MistakeProjectionService projection;

    public MistakeRecordListener(MistakeProjectionService projection) {
        this.projection = projection;
    }

    @ApplicationModuleListener(id = LISTENER_ID)
    public void on(ResultsEvents.AttemptSubmitted event) {
        projection.apply(event);
        LOG.debug("Attempt {} applied to mistake projection.", event.attemptId());
    }
}
