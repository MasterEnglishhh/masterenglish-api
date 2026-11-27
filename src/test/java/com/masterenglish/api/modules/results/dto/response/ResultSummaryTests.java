package com.masterenglish.api.modules.results.dto.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResultSummaryTests {

    @Test
    void wrongAndUnansweredDerived() {
        Instant now = Instant.parse("2026-11-27T00:00:00Z");
        PartBreakdownResultResponse p1 = PartBreakdownResultResponse.of(1, 6, 4, 5);
        assertThat(p1.wrongCount()).isEqualTo(1);
        assertThat(p1.unansweredCount()).isEqualTo(1);

        ResultSummaryResponse summary =
                ResultSummaryResponse.of(
                        24, 17, 22, 71, 8, 9, List.of(p1), now, now, "MANUAL", 600);
        assertThat(summary.wrongCount()).isEqualTo(5);
        assertThat(summary.unansweredCount()).isEqualTo(2);
    }

    @Test
    void nonToeicHasNullSectionsAndEmptyParts() {
        Instant now = Instant.parse("2026-11-27T00:00:00Z");
        ResultSummaryResponse summary =
                ResultSummaryResponse.of(
                        10, 6, 8, 60, null, null, List.of(), now, now, "MANUAL", 120);
        assertThat(summary.listeningCorrect()).isNull();
        assertThat(summary.readingCorrect()).isNull();
        assertThat(summary.partBreakdown()).isEmpty();
        assertThat(summary.wrongCount()).isEqualTo(2);
        assertThat(summary.unansweredCount()).isEqualTo(2);
    }
}
