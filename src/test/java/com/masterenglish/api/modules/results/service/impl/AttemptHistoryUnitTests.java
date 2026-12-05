package com.masterenglish.api.modules.results.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.PracticeEvents;
import com.masterenglish.api.modules.results.repository.AttemptRepository;
import com.masterenglish.api.modules.results.repository.AttemptRepository.AttemptHistoryRow;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

class AttemptHistoryUnitTests {

    private static final Instant NOW = Instant.parse("2026-11-25T03:00:00Z");

    private final AttemptRepository attempts = mock(AttemptRepository.class);
    private final UUID userId = UUID.randomUUID();

    private AttemptServiceImpl attemptService;
    private AttemptStatisticsServiceImpl statsService;

    @BeforeEach
    void setUp() {
        attemptService =
                new AttemptServiceImpl(
                        mock(IdentityEvents.class),
                        mock(PracticeEvents.class),
                        mock(ContentEvents.class),
                        attempts,
                        mock(AttemptGradingEngine.class),
                        mock(PlatformTransactionManager.class),
                        JsonMapper.builder().build(),
                        Clock.fixed(NOW, ZoneOffset.UTC),
                        new ResultsQueryWindow(
                                mock(com.masterenglish.api.common.events.NotificationEvents.class),
                                Clock.fixed(NOW, ZoneOffset.UTC)),
                        mock(com.masterenglish.api.common.events.LearningEvents.class),
                        null);
        statsService =
                new AttemptStatisticsServiceImpl(
                        attempts,
                        mock(
                                com.masterenglish.api.modules.results.repository
                                        .ResultsReportRepository.class),
                        mock(
                                com.masterenglish.api.modules.results.service.ResultsReportService
                                        .class));
    }

    @Test
    @DisplayName(
            "listAttempts từ chối status, sourceType hoặc category không hợp lệ với VALIDATION_ERROR và không phản xạ input")
    void rejectsInvalidFiltersWithoutEchoing() {
        Pageable pageable = PageRequest.of(0, 20);
        assertThatThrownBy(
                        () ->
                                attemptService.listAttempts(
                                        userId, "INVALID_SECRET", null, null, pageable))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).doesNotContain("INVALID_SECRET");
                        });
        assertThatThrownBy(
                        () ->
                                attemptService.listAttempts(
                                        userId, null, "TOEIC_PART_XYZ", null, pageable))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).doesNotContain("TOEIC_PART_XYZ");
                        });
        assertThatThrownBy(
                        () ->
                                attemptService.listAttempts(
                                        userId, null, null, "BAD_CATEGORY", pageable))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> {
                            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                            assertThat(ex.getMessage()).doesNotContain("BAD_CATEGORY");
                        });
    }

    @Test
    @DisplayName(
            "listAttempts chuẩn hóa bộ lọc, xử lý đúng topicIds và quy tắc score (null với TOEIC, % với GRAMMAR/VOCABULARY)")
    void normalizesFiltersTopicsAndScores() {
        UUID topicA = UUID.randomUUID();
        UUID topicB = UUID.randomUUID();
        UUID setToeic = UUID.randomUUID();

        AttemptHistoryRow grammarV2 =
                historyRow(
                        UUID.randomUUID(),
                        "GRAMMAR",
                        "GRAMMAR_TOPIC",
                        null,
                        topicA,
                        new UUID[0],
                        "SUBMITTED",
                        3,
                        2,
                        2,
                        2,
                        NOW.minusSeconds(120),
                        NOW.minusSeconds(10));
        AttemptHistoryRow toeicSubmitted =
                historyRow(
                        UUID.randomUUID(),
                        "TOEIC",
                        "PRACTICE_SET",
                        setToeic,
                        null,
                        new UUID[0],
                        "SUBMITTED",
                        10,
                        8,
                        2,
                        8,
                        NOW.minusSeconds(90),
                        NOW.minusSeconds(5));
        AttemptHistoryRow mixedOpen =
                historyRow(
                        UUID.randomUUID(),
                        "GRAMMAR",
                        "MIXED_GRAMMAR",
                        null,
                        null,
                        new UUID[] {topicA, topicB},
                        "IN_PROGRESS",
                        5,
                        null,
                        2,
                        null,
                        NOW.minusSeconds(60),
                        null);

        Pageable pageable = PageRequest.of(0, 10);
        when(attempts.findHistory(
                        userId,
                        true,
                        "SUBMITTED",
                        true,
                        "MIXED_GRAMMAR",
                        false,
                        "",
                        false,
                        null,
                        null,
                        0,
                        false,
                        new UUID(0, 0),
                        false,
                        new UUID(0, 0),
                        pageable))
                .thenReturn(
                        new PageImpl<>(List.of(grammarV2, toeicSubmitted, mixedOpen), pageable, 3));

        var page =
                attemptService.listAttempts(userId, " submitted ", "mixed_grammar", null, pageable);

        verify(attempts)
                .findHistory(
                        userId,
                        true,
                        "SUBMITTED",
                        true,
                        "MIXED_GRAMMAR",
                        false,
                        "",
                        false,
                        null,
                        null,
                        0,
                        false,
                        new UUID(0, 0),
                        false,
                        new UUID(0, 0),
                        pageable);
        assertThat(page.totalItems()).isEqualTo(3);

        assertThat(page.items().get(0).topicIds()).containsExactly(topicA);
        assertThat(page.items().get(0).score()).isEqualTo(67);

        assertThat(page.items().get(1).sourceSetId()).isEqualTo(setToeic);
        assertThat(page.items().get(1).topicIds()).isEmpty();
        assertThat(page.items().get(1).correctCount()).isEqualTo(8);
        assertThat(page.items().get(1).score()).isNull();

        assertThat(page.items().get(2).topicIds()).containsExactly(topicA, topicB);
        assertThat(page.items().get(2).score()).isNull();
    }

    @Test
    @DisplayName("getPracticeSummary từ chối timezone không hợp lệ và raw offset trước khi gọi SQL")
    void getPracticeSummaryRejectsInvalidTimezone() {
        for (String invalid :
                new String[] {
                    "Mars/Base", " ", "+07:00", "UTC+07:00", "GMT+07:00", "SystemV/AST4"
                }) {
            assertThatThrownBy(
                            () ->
                                    statsService.getPracticeSummary(
                                            userId, NOW.minusSeconds(86400), invalid))
                    .isInstanceOf(BusinessException.class)
                    .extracting(ex -> ((BusinessException) ex).getErrorCode())
                    .isEqualTo(ErrorCode.VALIDATION_ERROR);
        }
    }

    @Test
    @DisplayName("getPracticeSummary chuẩn hóa legacy IANA alias trước khi gọi SQL")
    void getPracticeSummaryCanonicalizesLegacyAlias() {
        when(attempts.findSubmittedLocalDays(userId, "Asia/Ho_Chi_Minh")).thenReturn(List.of());
        when(attempts.topicStatisticsSince(userId, NOW.minusSeconds(86400))).thenReturn(List.of());
        when(attempts.findRecentSubmittedGrammar(userId)).thenReturn(List.of());

        statsService.getPracticeSummary(userId, NOW.minusSeconds(86400), "Asia/Saigon");

        verify(attempts).findSubmittedLocalDays(userId, "Asia/Ho_Chi_Minh");
    }

    private static AttemptHistoryRow historyRow(
            UUID id,
            String category,
            String sourceType,
            UUID sourceSetId,
            UUID sourceTopicId,
            UUID[] topicIds,
            String status,
            int totalCount,
            Integer correctCount,
            int scoringVersion,
            Integer score,
            Instant startedAt,
            Instant submittedAt) {
        return new AttemptHistoryRow() {
            @Override
            public UUID getId() {
                return id;
            }

            @Override
            public String getCategory() {
                return category;
            }

            @Override
            public String getSourceType() {
                return sourceType;
            }

            @Override
            public UUID getSourceSetId() {
                return sourceSetId;
            }

            @Override
            public UUID getSourceTopicId() {
                return sourceTopicId;
            }

            @Override
            public UUID[] getTopicIds() {
                return topicIds;
            }

            @Override
            public String getStatus() {
                return status;
            }

            @Override
            public int getTotalCount() {
                return totalCount;
            }

            @Override
            public Integer getCorrectCount() {
                return correctCount;
            }

            @Override
            public int getScoringVersion() {
                return scoringVersion;
            }

            @Override
            public Integer getScore() {
                return score;
            }

            @Override
            public Instant getStartedAt() {
                return startedAt;
            }

            @Override
            public Instant getSubmittedAt() {
                return submittedAt;
            }

            @Override
            public Instant getHistoryAt() {
                return submittedAt == null ? startedAt : submittedAt;
            }

            @Override
            public Instant getEffectiveFinishedAt() {
                return submittedAt;
            }

            @Override
            public Integer getAnsweredCount() {
                return correctCount;
            }

            @Override
            public Integer getDurationSeconds() {
                return submittedAt == null ? null : 60;
            }

            @Override
            public Integer[] getPartNumbers() {
                return new Integer[0];
            }

            @Override
            public String getAttemptMode() {
                return "PRACTICE";
            }

            @Override
            public Integer getListeningCorrect() {
                return null;
            }

            @Override
            public Integer getReadingCorrect() {
                return null;
            }
        };
    }
}
