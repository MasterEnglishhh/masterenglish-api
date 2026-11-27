package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.events.PracticeEvents.SealGroup;
import com.masterenglish.api.common.events.PracticeEvents.SealQuestion;
import com.masterenglish.api.common.events.PracticeEvents.SealSource;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawGroup;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawMaterial;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawOption;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawQuestion;
import com.masterenglish.api.modules.practice.service.impl.SealModels.RawUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SealAssemblerTests {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void displayNumbersAreContiguousFromOne() {
        List<RawUnit> units =
                List.of(
                        standaloneQuestion(1, 4),
                        standaloneQuestion(2, 3),
                        standaloneQuestion(5, 4));
        SealSource source =
                SealAssembler.assemble(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        null,
                        null,
                        units,
                        objectMapper);
        assertThat(source.questions().stream().map(SealQuestion::displayNumber).toList())
                .containsExactly(1, 2, 3);
    }

    @Test
    void part6BlankMapMatchesSeedS01() {
        // S01 has 13 questions before Part 6 (2 P1 + 2 P2 + 3 P3 + 3 P4 + 3 P5 = 13), so P6 is
        // 14..17
        List<RawUnit> units = new ArrayList<>();
        for (int i = 0; i < 13; i++) {
            units.add(standaloneQuestion(5, 4));
        }
        UUID g3 = UUID.randomUUID();
        List<RawQuestion> p6Questions = new ArrayList<>();
        for (int pos = 1; pos <= 4; pos++) {
            p6Questions.add(groupedQuestion(g3, 6, pos, "b" + pos));
        }
        RawGroup group =
                new RawGroup(
                        g3,
                        UUID.randomUUID(),
                        "TOEIC",
                        6,
                        "TEXT_COMPLETION",
                        "Seed P6",
                        true,
                        List.of());
        units.add(new RawUnit(g3, group, p6Questions));

        SealSource source =
                SealAssembler.assemble(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        null,
                        null,
                        units,
                        objectMapper);
        assertThat(source.groups()).hasSize(1);
        SealGroup p6 = source.groups().get(0);
        assertThat(p6.blankDisplayNumbers())
                .containsExactlyInAnyOrderEntriesOf(Map.of("b1", 14, "b2", 15, "b3", 16, "b4", 17));
    }

    @Test
    void part1And2AreLabelOnly() {
        SealSource source =
                SealAssembler.assemble(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        null,
                        null,
                        List.of(
                                standaloneQuestion(1, 4),
                                standaloneQuestion(2, 3),
                                standaloneQuestion(5, 4)),
                        objectMapper);
        SealQuestion p1 = source.questions().get(0);
        SealQuestion p2 = source.questions().get(1);
        SealQuestion p5 = source.questions().get(2);

        assertThat(p1.optionDisplay()).isEqualTo("LABEL_ONLY");
        assertThat(p1.options().stream().map(o -> o.label()).toList())
                .containsExactly("A", "B", "C", "D");

        assertThat(p2.optionDisplay()).isEqualTo("LABEL_ONLY");
        assertThat(p2.options().stream().map(o -> o.label()).toList())
                .containsExactly("A", "B", "C");

        assertThat(p5.optionDisplay()).isEqualTo("TEXT");
    }

    @Test
    void speakerCountFromTranscript() {
        UUID g1 = UUID.randomUUID();
        String transcriptJson =
                """
                {"segments":[
                  {"type":"speech","speaker":"N","text":"Questions refer to..."},
                  {"type":"speech","speaker":"W-Am","text":"Hi"},
                  {"type":"speech","speaker":"M-Cn","text":"Hello"},
                  {"type":"speech","speaker":"W-Br","text":"Sure"},
                  {"type":"speech","speaker":"M-Cn","text":"Thanks"}
                ]}
                """;
        RawGroup group =
                new RawGroup(
                        g1,
                        UUID.randomUUID(),
                        "TOEIC",
                        3,
                        "CONVERSATION",
                        "Seed P3",
                        true,
                        List.of(
                                new RawMaterial(
                                        "transcript",
                                        "TRANSCRIPT",
                                        "AFTER_SUBMIT",
                                        3,
                                        null,
                                        transcriptJson)));
        List<RawQuestion> qs =
                List.of(
                        groupedQuestion(g1, 3, 1, null),
                        groupedQuestion(g1, 3, 2, null),
                        groupedQuestion(g1, 3, 3, null));

        SealSource source =
                SealAssembler.assemble(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "TOEIC",
                        3,
                        null,
                        List.of(new RawUnit(g1, group, qs)),
                        objectMapper);
        assertThat(source.groups().get(0).speakerCount()).isEqualTo(3);
    }

    private static RawUnit standaloneQuestion(int part, int optionCount) {
        UUID qId = UUID.randomUUID();
        List<RawOption> opts = new ArrayList<>();
        for (int i = 1; i <= optionCount; i++) {
            opts.add(
                    new RawOption(
                            UUID.randomUUID(), i, "Opt " + i, part <= 2 ? "M-Au" : null, i == 1));
        }
        RawQuestion q =
                new RawQuestion(
                        qId,
                        UUID.randomUUID(),
                        "TOEIC",
                        part,
                        null,
                        null,
                        "SINGLE_CHOICE",
                        "STANDARD",
                        "MEDIUM",
                        "STANDARD",
                        "FIXED",
                        null,
                        part <= 2 ? null : "Prompt",
                        null,
                        part == 2 ? "W-Br" : null,
                        part == 2 ? "Question?" : null,
                        "Explanation",
                        List.of(),
                        List.of(),
                        true,
                        Set.of(),
                        Set.of(),
                        null,
                        opts,
                        List.of());
        return new RawUnit(qId, null, List.of(q));
    }

    private static RawQuestion groupedQuestion(UUID groupId, int part, int pos, String blankKey) {
        List<RawOption> opts = new ArrayList<>();
        for (int i = 1; i <= 4; i++) {
            opts.add(new RawOption(UUID.randomUUID(), i, "Opt " + i, null, i == 1));
        }
        return new RawQuestion(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "TOEIC",
                part,
                groupId,
                pos,
                "SINGLE_CHOICE",
                "STANDARD",
                "MEDIUM",
                "STANDARD",
                "FIXED",
                blankKey,
                part == 6 ? null : "Prompt " + pos,
                null,
                null,
                null,
                "Explanation",
                List.of(),
                List.of(),
                true,
                Set.of(),
                Set.of(),
                null,
                opts,
                List.of());
    }
}
