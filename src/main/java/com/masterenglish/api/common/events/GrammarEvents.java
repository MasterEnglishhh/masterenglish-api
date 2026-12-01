package com.masterenglish.api.common.events;

import com.masterenglish.api.common.events.AiTutorEvents.Resource;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Synchronous queries answered by the grammar module. */
@Component
public class GrammarEvents {

    private final ModuleEvents events;

    GrammarEvents(ModuleEvents events) {
        this.events = events;
    }

    /** The lesson's currently published revision, or empty when the lesson is not visible. */
    public Optional<PublishedLessonRef> findPublishedLesson(UUID lessonId) {
        return events.request(reply -> new PublishedLessonRequested(lessonId, reply));
    }

    /** True when the topic is published and not archived. */
    public boolean isVisibleTopic(UUID topicId) {
        return events.request(reply -> new TopicVisibilityRequested(topicId, reply));
    }

    public List<VisibleTopicView> listVisibleTopics() {
        return events.request(VisibleTopicsRequested::new);
    }

    public List<VisibleLessonView> listVisibleLessons() {
        return events.request(VisibleLessonsRequested::new);
    }

    /** Every visible topic and every visible lesson, for learner progress aggregation. */
    public VisibleCatalog visibleCatalog() {
        return events.request(reply -> new VisibleCatalogRequested(reply));
    }

    public List<Resource> findAiTutorLessons(List<UUID> topicIds) {
        return events.request(reply -> new AiTutorLessonsRequested(List.copyOf(topicIds), reply));
    }

    public record PublishedLessonRef(UUID lessonId, UUID revisionId) {}

    public record VisibleTopicView(
            UUID id, String slug, String name, String difficulty, int sortOrder) {}

    public record VisibleLessonView(
            UUID id, UUID topicId, String title, int sortOrder, Short estimatedMinutes) {}

    public record PublishedLessonRequested(
            UUID lessonId, EventReply<Optional<PublishedLessonRef>> reply) {}

    public record TopicVisibilityRequested(UUID topicId, EventReply<Boolean> reply) {}

    public record VisibleTopicsRequested(EventReply<List<VisibleTopicView>> reply) {}

    public record VisibleLessonsRequested(EventReply<List<VisibleLessonView>> reply) {}

    /** Visible topics and lessons; a lesson is listed only when its topic is visible too. */
    public record VisibleCatalog(List<VisibleTopic> topics, List<VisibleLesson> lessons) {}

    public record VisibleTopic(UUID topicId, String name, int sortOrder) {}

    public record VisibleLesson(UUID lessonId, UUID topicId, UUID revisionId) {}

    public record VisibleCatalogRequested(EventReply<VisibleCatalog> reply) {}

    public record AiTutorLessonsRequested(List<UUID> topicIds, EventReply<List<Resource>> reply) {}
}
