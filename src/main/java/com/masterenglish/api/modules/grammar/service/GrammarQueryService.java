package com.masterenglish.api.modules.grammar.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import com.masterenglish.api.common.events.GrammarEvents.PublishedLessonRef;
import com.masterenglish.api.common.events.GrammarEvents.VisibleCatalog;
import com.masterenglish.api.common.events.GrammarEvents.VisibleLessonView;
import com.masterenglish.api.common.events.GrammarEvents.VisibleTopicView;
import com.masterenglish.api.modules.grammar.dto.response.GrammarLessonResponse;
import com.masterenglish.api.modules.grammar.dto.response.GrammarLessonSummaryResponse;
import com.masterenglish.api.modules.grammar.dto.response.GrammarTopicResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface GrammarQueryService {

    /** {@code difficulty} and {@code q} are already validated; null means no filter. */
    PageResponse<GrammarTopicResponse> listTopics(String difficulty, String q, Pageable pageable);

    VisibleCatalog visibleCatalog();

    List<GrammarLessonSummaryResponse> listLessons(UUID topicId);

    GrammarLessonResponse getLesson(UUID lessonId);

    Optional<PublishedLessonRef> findPublishedLesson(UUID lessonId);

    boolean isVisibleTopic(UUID topicId);

    List<VisibleTopicView> listAllVisibleTopics();

    List<VisibleLessonView> listAllVisibleLessons();

    List<Resource> findAiTutorLessons(List<UUID> topicIds);
}
