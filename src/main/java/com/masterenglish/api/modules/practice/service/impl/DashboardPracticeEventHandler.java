package com.masterenglish.api.modules.practice.service.impl;

import com.masterenglish.api.common.events.PracticeEvents.DashboardPracticeRequested;
import com.masterenglish.api.common.events.PracticeEvents.DashboardPracticeTargets;
import com.masterenglish.api.modules.practice.dto.request.PracticeSetQuery;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetAvailabilityResponse.Status;
import com.masterenglish.api.modules.practice.service.PracticeCatalogService;
import com.masterenglish.api.modules.practice.service.QuestionSelectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class DashboardPracticeEventHandler {
    private final PracticeCatalogService catalog;
    private final QuestionSelectionService selection;

    @EventListener
    void on(DashboardPracticeRequested event) {
        Integer toeicPart =
                event.rankedParts().stream()
                        .distinct()
                        .limit(7)
                        .filter(
                                part ->
                                        !catalog.list(
                                                        new PracticeSetQuery(
                                                                "TOEIC", part, null, null, null),
                                                        PageRequest.of(0, 1))
                                                .items()
                                                .isEmpty())
                        .findFirst()
                        .orElse(null);
        boolean vocabulary =
                catalog
                        .list(
                                new PracticeSetQuery("VOCABULARY", null, null, null, null),
                                PageRequest.of(0, 5))
                        .items()
                        .stream()
                        .anyMatch(
                                set ->
                                        selection.getAvailability(event.user(), set.id()).status()
                                                == Status.READY);
        event.reply().complete(new DashboardPracticeTargets(toeicPart, vocabulary));
    }
}
