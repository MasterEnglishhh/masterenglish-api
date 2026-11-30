package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.ContentEvents.MediaDescriptor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthoringContentAdapterTests {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID CLIP = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private static JsonNode convert(String json, Map<UUID, MediaDescriptor> media)
            throws Exception {
        return AuthoringContentAdapter.materials(MAPPER.readTree(json), ids -> media);
    }

    private static List<String> types(JsonNode inlines) {
        List<String> types = new ArrayList<>();
        inlines.forEach(inline -> types.add(inline.path("type").asText()));
        return types;
    }

    @Test
    void textSplitsParagraphsLinesAndBlanks() throws Exception {
        JsonNode out =
                convert(
                        "[{\"position\":1,\"document_key\":\"letter\",\"material_type\":\"TEXT\","
                                + "\"usage_role\":\"STIMULUS\",\"body\":\"A {{blank:b1}}{{blank:b2}}\\n\\nC\\nD\"}]",
                        Map.of());

        JsonNode material = out.get(0);
        assertThat(material.path("material_key").asText()).isEqualTo("letter");
        assertThat(material.path("material_type").asText()).isEqualTo("RICH_TEXT");
        assertThat(material.path("visibility").asText()).isEqualTo("BEFORE_SUBMIT");
        JsonNode blocks = material.path("body").path("blocks");
        assertThat(blocks).hasSize(2);
        JsonNode first = blocks.get(0).path("inlines");
        assertThat(types(first)).containsExactly("text", "blank", "blank");
        assertThat(first.get(0).path("text").asText()).isEqualTo("A ");
        assertThat(first.get(1).path("blank_key").asText()).isEqualTo("b1");
        assertThat(first.get(2).path("blank_key").asText()).isEqualTo("b2");
        assertThat(types(blocks.get(1).path("inlines"))).containsExactly("text", "break", "text");
    }

    @Test
    void leadingBlankHasNoEmptyText() throws Exception {
        JsonNode out =
                convert(
                        "[{\"position\":1,\"material_type\":\"TEXT\",\"body\":\"{{blank:b1}} xyz\"}]",
                        Map.of());

        assertThat(types(out.get(0).path("body").path("blocks").get(0).path("inlines")))
                .containsExactly("blank", "text");
    }

    @Test
    void m05MaterialPassesThroughUnchanged() throws Exception {
        String m05 =
                "{\"material_key\":\"graphic\",\"material_type\":\"TABLE\",\"visibility\":\"BEFORE_SUBMIT\","
                        + "\"position\":1,\"body\":{\"headers\":[\"a\"],\"rows\":[[\"b\"]]}}";

        JsonNode out = convert("[" + m05 + "]", Map.of());

        assertThat(out.get(0)).isEqualTo(MAPPER.readTree(m05));
    }

    @Test
    void textWithTranscriptRoleIsRejected() {
        assertThatThrownBy(
                        () ->
                                convert(
                                        "[{\"position\":1,\"material_type\":\"TEXT\","
                                                + "\"usage_role\":\"TRANSCRIPT\",\"body\":\"hi\"}]",
                                        Map.of()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void unknownAuthoringFieldIsRejected() {
        assertThatThrownBy(
                        () ->
                                convert(
                                        "[{\"position\":1,\"material_type\":\"TEXT\","
                                                + "\"color\":\"red\",\"body\":\"hi\"}]",
                                        Map.of()))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void audioTakesDurationFromMediaWhenAuthorOmitsIt() throws Exception {
        MediaDescriptor clip =
                new MediaDescriptor(CLIP, "AUDIO", "audio/mpeg", 4096L, 41_500, "READY");

        JsonNode out =
                convert(
                        "[{\"position\":1,\"material_type\":\"AUDIO\",\"usage_role\":\"STIMULUS\","
                                + "\"media_id\":\""
                                + CLIP
                                + "\"}]",
                        Map.of(CLIP, clip));

        JsonNode material = out.get(0);
        assertThat(material.path("material_type").asText()).isEqualTo("AUDIO");
        assertThat(material.path("media_asset_id").asText()).isEqualTo(CLIP.toString());
        assertThat(material.path("body").path("duration_seconds").asInt()).isEqualTo(42);
    }

    @Test
    void audioWithoutAnyDurationIsRejectedByTheM05Parser() throws Exception {
        JsonNode out =
                convert(
                        "[{\"position\":1,\"material_type\":\"AUDIO\",\"usage_role\":\"STIMULUS\","
                                + "\"media_id\":\""
                                + CLIP
                                + "\"}]",
                        Map.of());
        ContentEvents contentEvents = mock(ContentEvents.class);
        when(contentEvents.describeMedia(any())).thenReturn(Map.of());

        assertThatThrownBy(
                        () ->
                                SnapshotJsonSupport.parseAndValidateMaterials(
                                        out, contentEvents, "materials"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("duration_seconds");
    }

    @Test
    void vocabularyDeckInConfigMustMatchTheSetDeck() throws Exception {
        UUID setDeck = UUID.fromString("22222222-2222-4222-8222-222222222222");
        UUID configDeck = UUID.fromString("33333333-3333-4333-8333-333333333333");
        JsonNode setData =
                MAPPER.readTree(
                        "{\"deck_id\":\""
                                + setDeck
                                + "\",\"selection_config\":{\"version\":1,\"question_count\":1,\"deck_id\":\""
                                + configDeck
                                + "\"}}");

        assertThatThrownBy(() -> AuthoringContentAdapter.dynamicConfig("VOCABULARY", setData))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("phải khớp");
    }

    @Test
    void toeicAuthoringConfigBecomesTheSelectionShape() throws Exception {
        JsonNode setData =
                MAPPER.readTree(
                        "{\"part_number\":5,\"selection_config\":{\"version\":1,\"question_count\":20,"
                                + "\"difficulty\":\"MEDIUM\"}}");

        AuthoringContentAdapter.DynamicConfig dynamic =
                AuthoringContentAdapter.dynamicConfig("TOEIC", setData);

        assertThat(dynamic.config().path("questionCount").asInt()).isEqualTo(20);
        assertThat(dynamic.config().path("partNumbers").get(0).asInt()).isEqualTo(5);
        assertThat(dynamic.config().path("difficulty").asText()).isEqualTo("MEDIUM");
        assertThat(dynamic.config().has("version")).isFalse();
        assertThat(dynamic.deckId()).isNull();
    }
}
