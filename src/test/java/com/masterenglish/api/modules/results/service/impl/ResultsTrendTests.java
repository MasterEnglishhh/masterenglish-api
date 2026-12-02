package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.masterenglish.api.common.events.NotificationEvents;
import com.masterenglish.api.modules.results.dto.request.ResultsReportQuery;
import com.masterenglish.api.modules.results.dto.response.StatisticsCountsResponse;
import com.masterenglish.api.modules.results.repository.ResultsReportRepository;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ResultsTrendTests {
    @Test
    void weeksClipToRangeAndUseWeightedCountsWithEmptyPreviousPeriod() {
        var reports = mock(ResultsReportRepository.class);
        var windows =
                new ResultsQueryWindow(
                        mock(NotificationEvents.class),
                        Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneOffset.UTC));
        var first = day("2026-11-04", 1, 1);
        var next = day("2026-11-05", 9, 0);
        when(reports.daily(
                        any(),
                        anyString(),
                        anyString(),
                        any(),
                        any(),
                        anyInt(),
                        anyBoolean(),
                        any(),
                        anyString()))
                .thenReturn(List.of(first, next));
        var result =
                new ResultsReportServiceImpl(reports, windows)
                        .trends(
                                UUID.randomUUID(),
                                new ResultsReportQuery(
                                        null,
                                        null,
                                        null,
                                        null,
                                        LocalDate.parse("2026-11-04"),
                                        LocalDate.parse("2026-11-10"),
                                        "UTC"),
                                "WEEK");
        assertThat(result.points()).hasSize(2);
        assertThat(result.points().getFirst().from()).isEqualTo(LocalDate.parse("2026-11-04"));
        assertThat(result.points().getFirst().to()).isEqualTo(LocalDate.parse("2026-11-08"));
        assertThat(result.points().getFirst().accuracyPercent()).isEqualTo(10);
        assertThat(result.points().getLast().to()).isEqualTo(LocalDate.parse("2026-11-10"));
        assertThat(result.points().getLast().accuracyPercent()).isNull();
        assertThat(result.comparison().period().from()).isEqualTo(LocalDate.parse("2026-10-28"));
        assertThat(result.comparison().previous().sampleSize()).isZero();
        assertThat(result.comparison().accuracyDeltaPoints()).isNull();
    }

    @Test
    void accuracyRoundsHalfUpAndSampleThresholdIsTwenty() {
        assertThat(StatisticsCountsResponse.of(1, 8, 1, 7, 0).accuracyPercent()).isEqualTo(13);
        assertThat(StatisticsCountsResponse.of(1, 19, 1, 18, 0).insufficientData()).isTrue();
        assertThat(StatisticsCountsResponse.of(1, 20, 1, 19, 0).insufficientData()).isFalse();
        assertThat(StatisticsCountsResponse.of(0, 0, 0, 0, 0).accuracyPercent()).isNull();
    }

    private ResultsReportRepository.DailyRow day(String date, long questions, long correct) {
        var row = mock(ResultsReportRepository.DailyRow.class);
        when(row.getDay()).thenReturn(date);
        when(row.getAttemptCount()).thenReturn(1L);
        when(row.getQuestionCount()).thenReturn(questions);
        when(row.getCorrectCount()).thenReturn(correct);
        when(row.getWrongCount()).thenReturn(questions - correct);
        return row;
    }
}
