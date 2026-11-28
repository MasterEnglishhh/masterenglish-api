package com.masterenglish.api.modules.learning.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/** A4: learning SQL must never read the tables owned by results (T5 §3.M5). */
class LearningSqlBoundaryTests {

    private static final Pattern RESULTS_TABLES =
            Pattern.compile(
                    "\\b(attempts|attempt_answers|attempt_question_snapshots"
                            + "|attempt_group_snapshots|attempt_snapshot_options"
                            + "|attempt_media_refs|attempt_source_topics)\\b",
                    Pattern.CASE_INSENSITIVE);

    @Test
    void learningQueriesDoNotTouchResultsTables() {
        List<Class<?>> repositories =
                List.of(
                        MistakeRecordRepository.class,
                        LessonProgressRepository.class,
                        UserSavedWordRepository.class,
                        UserWordProgressRepository.class,
                        WordReviewRepository.class);
        int queries = 0;
        for (Class<?> repository : repositories) {
            for (Method method : repository.getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query == null) {
                    continue;
                }
                queries++;
                assertThat(query.value())
                        .as("%s.%s", repository.getSimpleName(), method.getName())
                        .doesNotContainPattern(RESULTS_TABLES);
            }
        }
        assertThat(queries).isPositive();
    }
}
