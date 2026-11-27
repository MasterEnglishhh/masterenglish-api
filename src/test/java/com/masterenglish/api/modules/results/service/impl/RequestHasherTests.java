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
}
