package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.ResultsEvents.TutorQuestionContext;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.TutorOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.TutorQuestionRow;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

class TutorContextServiceTests {

    @ParameterizedTest
    @NullSource
    @ValueSource(booleans = {false, true})
    void mapsUnansweredIncorrectAndCorrectAnswersWithoutIdentifiers(Boolean selectedAnswerCorrect) {
        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID selectedOptionId = selectedAnswerCorrect == null ? null : UUID.randomUUID();
        UUID correctOptionId =
                selectedAnswerCorrect != null && selectedAnswerCorrect
                        ? selectedOptionId
                        : UUID.randomUUID();
        UUID questionRevision = UUID.randomUUID();
        UUID groupRevision = UUID.randomUUID();

        TutorQuestionRow row = Mockito.mock(TutorQuestionRow.class);
        when(row.getCategory()).thenReturn("TOEIC");
        when(row.getStatus()).thenReturn("SUBMITTED");
        when(row.getPartNumber()).thenReturn(3);
        when(row.getQuestionJson())
                .thenReturn(
                        """
                        {"question_kind":"LISTENING","prompt":"Which train leaves first?",
                         "meta":{"topic_ids":["%s"],"word_sense_ids":["%s"]},
                         "materials":[{"material_key":"passage","material_type":"TRANSCRIPT","position":1,
                           "body":{"text":"The train departs at noon.","id":"must-not-leak","revisionId":"must-not-leak-camel"}}]}
                        """
                                .formatted(UUID.randomUUID(), UUID.randomUUID()));
        when(row.getAnswerKeyJson())
                .thenReturn(
                        """
                        {"correct_option_snapshot_id":"%s","explanation":"Noon is earlier.",
                         "evidence":[{"material_key":"passage","anchor":"line-1"}],
                         "prompt_transcript":{"speaker":"A","text":"When does it leave?"},
                         "option_transcripts":[{"label":"A","speaker":"B","text":"At noon"}]}
                        """
                                .formatted(correctOptionId));
        when(row.getSourceRevisionId()).thenReturn(questionRevision);
        when(row.getGroupSourceRevisionId()).thenReturn(groupRevision);
        when(row.getSelectedOptionId()).thenReturn(selectedOptionId);
        when(row.getIsCorrect()).thenReturn(selectedAnswerCorrect);
        when(row.getGroupPublicJson())
                .thenReturn(
                        """
                        {"materials":[{"material_key":"group","material_type":"TEXT","position":1,
                        "body":{"text":"Station announcement"}}]}
                        """);
        when(row.getGroupPrivateJson()).thenReturn(null);

        TutorOptionRow correct = option(correctOptionId, "A", "At noon");
        TutorOptionRow selected =
                selectedOptionId == null || selectedOptionId.equals(correctOptionId)
                        ? null
                        : option(selectedOptionId, "B", "At one");
        List<TutorOptionRow> options =
                selected == null ? List.of(correct) : List.of(correct, selected);

        AttemptRepository repository = Mockito.mock(AttemptRepository.class);
        when(repository.findTutorQuestion(userId, attemptId, snapshotId))
                .thenReturn(Optional.of(row));
        when(repository.findTutorOptions(attemptId, snapshotId)).thenReturn(options);

        TutorQuestionContext context =
                new TutorContextService(repository, new ObjectMapper())
                        .getTutorContext(userId, attemptId, snapshotId);

        assertThat(context.providerContext().toString())
                .doesNotContain(userId.toString())
                .doesNotContain(attemptId.toString())
                .doesNotContain(snapshotId.toString())
                .doesNotContain("must-not-leak")
                .doesNotContain("must-not-leak-camel");
        assertThat(context.sourceRevisionIds())
                .containsExactlyInAnyOrder(questionRevision, groupRevision);
        assertThat(context.providerContext().path("correctOptionLabel").asText()).isEqualTo("A");
        assertThat(context.providerContext().path("promptTranscript").path("text").asText())
                .isEqualTo("When does it leave?");
        assertThat(context.providerContext().path("groupMaterials")).hasSize(1);
        assertThat(context.providerContext().path("answerOutcome").asText())
                .isEqualTo(
                        selectedAnswerCorrect == null
                                ? "UNANSWERED"
                                : selectedAnswerCorrect ? "CORRECT" : "INCORRECT");
    }

    @Test
    void recordsLimitationsForLegacySnapshotWithoutProvenanceOrGroupMaterials() {
        UUID userId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID snapshotId = UUID.randomUUID();
        UUID correctOptionId = UUID.randomUUID();
        TutorQuestionRow row = Mockito.mock(TutorQuestionRow.class);
        when(row.getCategory()).thenReturn("GRAMMAR");
        when(row.getStatus()).thenReturn("SUBMITTED");
        when(row.getQuestionJson()).thenReturn("{\"meta\":{},\"materials\":[]}");
        when(row.getAnswerKeyJson())
                .thenReturn("{\"correct_option_snapshot_id\":\"%s\"}".formatted(correctOptionId));
        when(row.getGroupPublicJson()).thenReturn(null);

        AttemptRepository repository = Mockito.mock(AttemptRepository.class);
        when(repository.findTutorQuestion(userId, attemptId, snapshotId))
                .thenReturn(Optional.of(row));
        when(repository.findTutorOptions(attemptId, snapshotId)).thenReturn(List.of());

        TutorQuestionContext context =
                new TutorContextService(repository, new ObjectMapper())
                        .getTutorContext(userId, attemptId, snapshotId);

        assertThat(context.sourceRevisionIds()).isEmpty();
        assertThat(context.providerContext().path("contextLimitations").toString())
                .contains("SOURCE_REVISION_PROVENANCE_UNAVAILABLE")
                .contains("CORRECT_OPTION_LABEL_UNAVAILABLE");
    }

    private static TutorOptionRow option(UUID id, String label, String body) {
        TutorOptionRow option = Mockito.mock(TutorOptionRow.class);
        when(option.getId()).thenReturn(id);
        when(option.getLabel()).thenReturn(label);
        when(option.getBody()).thenReturn(body);
        return option;
    }
}
