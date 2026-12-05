package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;

import com.masterenglish.api.modules.results.dto.request.SourceRequest;
import com.masterenglish.api.modules.results.dto.request.StartAttemptRequest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RequestHasherTests {

    private static final UUID SET_ID = UUID.fromString("e5000000-0030-4000-8000-000000000001");
    private static final UUID TOPIC_A = UUID.fromString("e5000000-0050-4000-8000-000000000001");
    private static final UUID TOPIC_B = UUID.fromString("e5000000-0050-4000-8000-000000000002");

    @Test
    void m05CanonicalHashesRemainUnchanged() {
        assertThat(
                        RequestHasher.hash(
                                new StartAttemptRequest(
                                        new SourceRequest("PRACTICE_SET", SET_ID, null, null),
                                        null,
                                        null)))
                .isEqualTo("a2cb8c6368f2d3a97f9dd23a26aa07a3c3cc7698a55095f3835a1852a7a0906c");
        assertThat(
                        RequestHasher.hash(
                                new StartAttemptRequest(
                                        new SourceRequest("GRAMMAR_TOPIC", null, TOPIC_A, null),
                                        10,
                                        null)))
                .isEqualTo("024f5e23b17e7940a7ebb286de9dd76f8269e84d96083cffc6ec0e8f3047956e");
        assertThat(
                        RequestHasher.hash(
                                new StartAttemptRequest(
                                        new SourceRequest(
                                                "MIXED_GRAMMAR",
                                                null,
                                                null,
                                                List.of(TOPIC_A, TOPIC_B)),
                                        10,
                                        null)))
                .isEqualTo("4ba118573a04c59411f9a5aa2185b89d7c5d3a807168fcd71e8fb985ac263b54");
    }

    @Test
    void mistakeOrderIsCanonicalButDifferentSelectionChangesHash() {
        String hash =
                RequestHasher.hash(
                        new StartAttemptRequest(
                                new SourceRequest(
                                        "MISTAKES", null, null, null, List.of(TOPIC_A, TOPIC_B)),
                                null,
                                null));
        assertThat(
                        RequestHasher.hash(
                                new StartAttemptRequest(
                                        new SourceRequest(
                                                "MISTAKES",
                                                null,
                                                null,
                                                null,
                                                List.of(TOPIC_B, TOPIC_A)),
                                        null,
                                        null)))
                .isEqualTo(hash);
        assertThat(
                        RequestHasher.hash(
                                new StartAttemptRequest(
                                        new SourceRequest(
                                                "MISTAKES", null, null, null, List.of(TOPIC_A)),
                                        null,
                                        null)))
                .isNotEqualTo(hash);
    }

    @Test
    void modeDefaultHashesEqual() {
        StartAttemptRequest omittedMode =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null), null, null);
        StartAttemptRequest explicitPractice =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null), null, "PRACTICE");

        assertThat(RequestHasher.hash(omittedMode)).isEqualTo(RequestHasher.hash(explicitPractice));
    }

    @Test
    void topicOrderIrrelevant() {
        StartAttemptRequest firstOrder =
                new StartAttemptRequest(
                        new SourceRequest("MIXED_GRAMMAR", null, null, List.of(TOPIC_A, TOPIC_B)),
                        10,
                        "PRACTICE");
        StartAttemptRequest reversedOrder =
                new StartAttemptRequest(
                        new SourceRequest("MIXED_GRAMMAR", null, null, List.of(TOPIC_B, TOPIC_A)),
                        10,
                        null);

        assertThat(RequestHasher.hash(firstOrder)).isEqualTo(RequestHasher.hash(reversedOrder));
    }

    @Test
    void uuidCaseIrrelevant() {
        UUID upper = UUID.fromString("E5000000-0030-4000-8000-000000000001");
        UUID lower = UUID.fromString("e5000000-0030-4000-8000-000000000001");

        String h1 =
                RequestHasher.hash(
                        new StartAttemptRequest(
                                new SourceRequest("PRACTICE_SET", upper, null, null), null, null));
        String h2 =
                RequestHasher.hash(
                        new StartAttemptRequest(
                                new SourceRequest("PRACTICE_SET", lower, null, null),
                                null,
                                "PRACTICE"));

        assertThat(h1).isEqualTo(h2).hasSize(64);
    }

    @Test
    void partNumbersOrderIrrelevantAndDistinctSelectionOrTimeLimitChangesHash() {
        StartAttemptRequest firstOrder =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null, null, List.of(1, 5)),
                        null,
                        "PRACTICE",
                        900);
        StartAttemptRequest reversedOrder =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null, null, List.of(5, 1)),
                        null,
                        null,
                        900);
        StartAttemptRequest differentParts =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null, null, List.of(1)),
                        null,
                        "PRACTICE",
                        900);
        StartAttemptRequest differentTime =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null, null, List.of(1, 5)),
                        null,
                        "PRACTICE",
                        1800);
        StartAttemptRequest emptyParts =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null, null, List.of()),
                        null,
                        "PRACTICE",
                        null);
        StartAttemptRequest omittedParts =
                new StartAttemptRequest(
                        new SourceRequest("PRACTICE_SET", SET_ID, null, null), null, "PRACTICE");

        assertThat(RequestHasher.hash(firstOrder)).isEqualTo(RequestHasher.hash(reversedOrder));
        assertThat(RequestHasher.hash(firstOrder)).isNotEqualTo(RequestHasher.hash(differentParts));
        assertThat(RequestHasher.hash(firstOrder)).isNotEqualTo(RequestHasher.hash(differentTime));
        assertThat(RequestHasher.hash(emptyParts)).isEqualTo(RequestHasher.hash(omittedParts));
    }
}
