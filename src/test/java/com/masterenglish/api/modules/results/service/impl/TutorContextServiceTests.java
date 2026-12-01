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
                         "refs":[{"material_key":"group","anchor":"section-1"},{"material_key":"passage"}],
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
        assertThat(context.providerContext().path("schemaVersion").asInt()).isEqualTo(2);
        assertThat(context.providerContext().at("/questionRefs/0/materialKey").asText())
                .isEqualTo("group");
        assertThat(context.providerContext().at("/questionRefs/0/anchor").asText())
                .isEqualTo("section-1");
        assertThat(context.providerContext().at("/questionRefs/1/anchor").isNull()).isTrue();
        assertThat(context.providerContext().at("/evidence/0/materialKey").asText())
                .isEqualTo("passage");
        assertThat(context.providerContext().at("/evidence/0/anchor").asText()).isEqualTo("line-1");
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
        assertThat(context.providerContext().path("questionRefs")).isEmpty();
        assertThat(context.providerContext().path("evidence")).isEmpty();
        assertThat(context.providerContext().path("contextLimitations").toString())
                .contains("SOURCE_REVISION_PROVENANCE_UNAVAILABLE")
                .contains("CORRECT_OPTION_LABEL_UNAVAILABLE");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "GRAMMAR, 0, MULTIPLE_CHOICE, 0",
        "TOEIC, 5, TEXT, 0",
        "TOEIC, 6, BLANK_FILL, 1",
        "TOEIC, 6, SENTENCE_INSERTION, 1",
        "TOEIC, 7, TEXT, 1",
        "TOEIC, 7, GRAPHIC, 2"
    })
    void projectsOnlySealedQuestionRefsForReadingAndGrammar(
            String category, int part, String kind, int documentCount) throws Exception {
        UUID user = UUID.randomUUID();
        UUID attempt = UUID.randomUUID();
        UUID snapshot = UUID.randomUUID();
        UUID correct = UUID.randomUUID();
        var json = new ObjectMapper();
        var question =
                json.createObjectNode()
                        .put("question_kind", kind)
                        .put("prompt", "Select the answer.");
        if ("BLANK_FILL".equals(kind)) question.put("blank_key", "blank-2");
        if ("SENTENCE_INSERTION".equals(kind))
            question.put("insert_sentence", "Please reply by Tuesday.");
        var group = json.createObjectNode();
        var materials = group.putArray("materials");
        for (int i = 0; i < documentCount; i++) {
            materials
                    .addObject()
                    .put("material_key", "doc-" + i)
                    .put("material_type", i == 1 ? "TABLE" : "RICH_TEXT")
                    .putObject("body")
                    .put("text", "Sealed reading text");
        }
        if (documentCount > 0) {
            question.putArray("refs")
                    .addObject()
                    .put("material_key", "doc-" + (documentCount - 1))
                    .put("anchor", documentCount == 2 ? "row-2" : "paragraph-1");
        }
        var row = Mockito.mock(TutorQuestionRow.class);
        when(row.getCategory()).thenReturn(category);
        when(row.getStatus()).thenReturn("SUBMITTED");
        when(row.getPartNumber()).thenReturn(part == 0 ? null : part);
        when(row.getQuestionJson()).thenReturn(question.toString());
        when(row.getGroupPublicJson()).thenReturn(documentCount == 0 ? null : group.toString());
        if (documentCount > 0) when(row.getGroupSourceRevisionId()).thenReturn(UUID.randomUUID());
        when(row.getSourceRevisionId()).thenReturn(UUID.randomUUID());
        when(row.getAnswerKeyJson())
                .thenReturn(
                        json.createObjectNode()
                                .put("correct_option_snapshot_id", correct.toString())
                                .toString());
        var repository = Mockito.mock(AttemptRepository.class);
        when(repository.findTutorQuestion(user, attempt, snapshot)).thenReturn(Optional.of(row));
        var canonical = option(correct, "B", "Tuesday");
        when(repository.findTutorOptions(attempt, snapshot)).thenReturn(List.of(canonical));

        var context =
                new TutorContextService(repository, json)
                        .getTutorContext(user, attempt, snapshot)
                        .providerContext();
        assertThat(context.path("correctOptionLabel").asText()).isEqualTo("B");
        assertThat(context.path("evidence")).isEmpty();
        assertThat(context.path("groupMaterials")).hasSize(documentCount);
        assertThat(context.path("questionRefs")).hasSize(documentCount == 0 ? 0 : 1);
        if (documentCount > 0) {
            assertThat(context.at("/questionRefs/0/materialKey").asText())
                    .isEqualTo("doc-" + (documentCount - 1));
            assertThat(context.at("/questionRefs/0/anchor").asText())
                    .isEqualTo(documentCount == 2 ? "row-2" : "paragraph-1");
        }
        assertThat(context.path("blankKey").asText(null))
                .isEqualTo(question.path("blank_key").asText(null));
        assertThat(context.path("insertSentence").asText(null))
                .isEqualTo(question.path("insert_sentence").asText(null));
        Mockito.verify(repository).findTutorQuestion(user, attempt, snapshot);
        Mockito.verify(repository).findTutorOptions(attempt, snapshot);
        Mockito.verifyNoMoreInteractions(repository);
    }

    private static TutorOptionRow option(UUID id, String label, String body) {
        TutorOptionRow option = Mockito.mock(TutorOptionRow.class);
        when(option.getId()).thenReturn(id);
        when(option.getLabel()).thenReturn(label);
        when(option.getBody()).thenReturn(body);
        return option;
    }
}
