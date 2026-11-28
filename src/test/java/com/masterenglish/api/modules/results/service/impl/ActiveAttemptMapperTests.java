package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.masterenglish.api.modules.results.dto.response.ActiveAttemptResponse;
import com.masterenglish.api.modules.results.dto.response.AttemptResultResponse;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.PublicQuestionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultAnswerRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultGroupRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultHeaderRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultOptionRow;
import com.masterenglish.api.modules.results.repository.AttemptRepository.ResultQuestionRow;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ActiveAttemptMapperTests {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-11-28T12:00:00Z");

    @Test
    void consecutiveAttemptsSharingJsonTemplatesReturnPerAttemptMediaUrls() {
        UUID setId = UUID.randomUUID();
        UUID groupMediaId = UUID.randomUUID();
        UUID questionMediaId = UUID.randomUUID();
        UUID privateMediaId = UUID.randomUUID();

        String sharedGroupPublicJson =
                "{\"group_type\":\"CONVERSATION\",\"title\":\"Shared G\",\"speaker_count\":2,"
                        + "\"materials\":[{\"material_key\":\"g_audio\",\"material_type\":\"AUDIO\","
                        + "\"position\":1,\"media_asset_id\":\""
                        + groupMediaId
                        + "\",\"body\":{\"duration_seconds\":30}}]}";
        String sharedGroupPrivateJson =
                "{\"materials\":[{\"material_key\":\"g_tr\",\"material_type\":\"TRANSCRIPT\","
                        + "\"position\":2,\"media_asset_id\":\""
                        + privateMediaId
                        + "\",\"body\":{\"segments\":[]}}]}";
        String sharedQuestionJson =
                "{\"question_kind\":\"STANDARD\",\"option_display\":\"LABEL_ONLY\","
                        + "\"prompt\":null,\"refs\":[],"
                        + "\"materials\":[{\"material_key\":\"q_img\",\"material_type\":\"IMAGE\","
                        + "\"position\":1,\"media_asset_id\":\""
                        + questionMediaId
                        + "\",\"body\":{\"width\":800}}]}";

        UUID attempt1 = UUID.randomUUID();
        UUID attempt2 = UUID.randomUUID();

        ActiveAttemptResponse active1 =
                ActiveAttemptMapper.map(
                        activeHeader(attempt1, setId),
                        List.of(publicGroup(UUID.randomUUID(), sharedGroupPublicJson)),
                        List.of(publicQuestion(UUID.randomUUID(), sharedQuestionJson)),
                        List.of(),
                        List.of(),
                        MAPPER);
        ActiveAttemptResponse active2 =
                ActiveAttemptMapper.map(
                        activeHeader(attempt2, setId),
                        List.of(publicGroup(UUID.randomUUID(), sharedGroupPublicJson)),
                        List.of(publicQuestion(UUID.randomUUID(), sharedQuestionJson)),
                        List.of(),
                        List.of(),
                        MAPPER);

        assertThat(active1.groups().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt1 + "/media/" + groupMediaId);
        assertThat(active2.groups().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + groupMediaId);
        assertThat(active1.questions().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt1 + "/media/" + questionMediaId);
        assertThat(active2.questions().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + questionMediaId);

        UUID qSnap1 = UUID.randomUUID();
        UUID qSnap2 = UUID.randomUUID();
        UUID opt1 = UUID.randomUUID();
        UUID opt2 = UUID.randomUUID();

        AttemptResultResponse res1 =
                AttemptResultMapper.map(
                        resultHeader(attempt1, setId),
                        List.of(
                                resultGroup(
                                        UUID.randomUUID(),
                                        sharedGroupPublicJson,
                                        sharedGroupPrivateJson)),
                        List.of(resultQuestion(qSnap1, sharedQuestionJson, opt1)),
                        List.of(resultOption(qSnap1, opt1)),
                        List.of(resultAnswer(qSnap1, opt1)),
                        MAPPER);
        AttemptResultResponse res2 =
                AttemptResultMapper.map(
                        resultHeader(attempt2, setId),
                        List.of(
                                resultGroup(
                                        UUID.randomUUID(),
                                        sharedGroupPublicJson,
                                        sharedGroupPrivateJson)),
                        List.of(resultQuestion(qSnap2, sharedQuestionJson, opt2)),
                        List.of(resultOption(qSnap2, opt2)),
                        List.of(resultAnswer(qSnap2, opt2)),
                        MAPPER);

        assertThat(res1.groups().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt1 + "/media/" + groupMediaId);
        assertThat(res2.groups().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + groupMediaId);
        assertThat(res1.groups().getFirst().reviewMaterials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt1 + "/media/" + privateMediaId);
        assertThat(res2.groups().getFirst().reviewMaterials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + privateMediaId);
        assertThat(res1.questions().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt1 + "/media/" + questionMediaId);
        assertThat(res2.questions().getFirst().materials().getFirst().mediaUrl())
                .isEqualTo("/api/v1/attempts/" + attempt2 + "/media/" + questionMediaId);
    }

    private static AttemptHeaderRow activeHeader(UUID attemptId, UUID setId) {
        AttemptHeaderRow row = mock(AttemptHeaderRow.class);
        when(row.getId()).thenReturn(attemptId);
        when(row.getCategory()).thenReturn("TOEIC");
        when(row.getAttemptMode()).thenReturn("PRACTICE");
        when(row.getStatus()).thenReturn("IN_PROGRESS");
        when(row.getSourceType()).thenReturn("PRACTICE_SET");
        when(row.getSourceSetId()).thenReturn(setId);
        when(row.getTopicIds()).thenReturn(new UUID[0]);
        when(row.getTotalCount()).thenReturn(1);
        when(row.getStartedAt()).thenReturn(NOW);
        when(row.getLastActiveAt()).thenReturn(NOW);
        return row;
    }

    private static PublicGroupRow publicGroup(UUID id, String publicJson) {
        PublicGroupRow row = mock(PublicGroupRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getOrdinal()).thenReturn(1);
        when(row.getPartNumber()).thenReturn(3);
        when(row.getPublicJson()).thenReturn(publicJson);
        return row;
    }

    private static PublicQuestionRow publicQuestion(UUID id, String questionJson) {
        PublicQuestionRow row = mock(PublicQuestionRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getPosition()).thenReturn(1);
        when(row.getDisplayNumber()).thenReturn(1);
        when(row.getPartNumber()).thenReturn(2);
        when(row.getQuestionJson()).thenReturn(questionJson);
        return row;
    }

    private static ResultHeaderRow resultHeader(UUID attemptId, UUID setId) {
        ResultHeaderRow row = mock(ResultHeaderRow.class);
        when(row.getId()).thenReturn(attemptId);
        when(row.getCategory()).thenReturn("TOEIC");
        when(row.getAttemptMode()).thenReturn("PRACTICE");
        when(row.getStatus()).thenReturn("SUBMITTED");
        when(row.getSourceType()).thenReturn("PRACTICE_SET");
        when(row.getSourceSetId()).thenReturn(setId);
        when(row.getTopicIds()).thenReturn(new UUID[0]);
        when(row.getTotalCount()).thenReturn(1);
        when(row.getCorrectCount()).thenReturn(1);
        when(row.getAnsweredCount()).thenReturn(1);
        when(row.getStartedAt()).thenReturn(NOW.minusSeconds(30));
        when(row.getSubmittedAt()).thenReturn(NOW);
        when(row.getEffectiveFinishedAt()).thenReturn(NOW);
        when(row.getSubmitReason()).thenReturn("MANUAL");
        when(row.getDurationSeconds()).thenReturn(30);
        return row;
    }

    private static ResultGroupRow resultGroup(UUID id, String publicJson, String privateJson) {
        ResultGroupRow row = mock(ResultGroupRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getOrdinal()).thenReturn(1);
        when(row.getPartNumber()).thenReturn(3);
        when(row.getPublicJson()).thenReturn(publicJson);
        when(row.getPrivateJson()).thenReturn(privateJson);
        return row;
    }

    private static ResultQuestionRow resultQuestion(
            UUID id, String questionJson, UUID correctOptId) {
        ResultQuestionRow row = mock(ResultQuestionRow.class);
        when(row.getId()).thenReturn(id);
        when(row.getPosition()).thenReturn(1);
        when(row.getDisplayNumber()).thenReturn(1);
        when(row.getPartNumber()).thenReturn(2);
        when(row.getQuestionJson()).thenReturn(questionJson);
        when(row.getAnswerKeyJson())
                .thenReturn(
                        "{\"correct_option_snapshot_id\":\""
                                + correctOptId
                                + "\",\"correct_option_ordinal\":1,"
                                + "\"explanation\":\"Ok\",\"evidence\":[]}");
        return row;
    }

    private static ResultOptionRow resultOption(UUID snapId, UUID optId) {
        ResultOptionRow row = mock(ResultOptionRow.class);
        when(row.getSnapshotId()).thenReturn(snapId);
        when(row.getId()).thenReturn(optId);
        when(row.getLabel()).thenReturn("A");
        when(row.getBody()).thenReturn(null);
        return row;
    }

    private static ResultAnswerRow resultAnswer(UUID snapId, UUID optId) {
        ResultAnswerRow row = mock(ResultAnswerRow.class);
        when(row.getSnapshotId()).thenReturn(snapId);
        when(row.getSelectedOptionId()).thenReturn(optId);
        when(row.getIsCorrect()).thenReturn(true);
        return row;
    }
}
