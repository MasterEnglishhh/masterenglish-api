package com.masterenglish.api.modules.practice.service;

import com.masterenglish.api.common.events.PracticeEvents.SealRequest;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import java.util.UUID;

public interface QuestionSelectionService {

    SealSource prepareSeal(UUID requestId, SealRequest request);
}
