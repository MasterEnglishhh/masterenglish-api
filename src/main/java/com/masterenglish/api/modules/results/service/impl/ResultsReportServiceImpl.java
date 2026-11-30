package com.masterenglish.api.modules.results.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.modules.results.dto.request.ResultsReportQuery;
import com.masterenglish.api.modules.results.dto.response.*;
import com.masterenglish.api.modules.results.repository.ResultsReportRepository;
import com.masterenglish.api.modules.results.repository.ResultsReportRepository.AggregateRow;
import com.masterenglish.api.modules.results.repository.ResultsReportRepository.CountRow;
import com.masterenglish.api.modules.results.service.ResultsReportService;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.stream.IntStream;
import org.springframework.stereotype.Service;

@Service
public class ResultsReportServiceImpl implements ResultsReportService {
    private final ResultsReportRepository reports;
    private final ResultsQueryWindow windows;
    private static final UUID NIL = new UUID(0, 0);
    private static final Set<String> CATEGORIES = Set.of("GRAMMAR", "VOCABULARY", "TOEIC");
    private static final Set<String> SOURCES =
            Set.of("GRAMMAR_TOPIC", "MIXED_GRAMMAR", "PRACTICE_SET", "MISTAKES");

    public ResultsReportServiceImpl(ResultsReportRepository reports, ResultsQueryWindow windows) {
        this.reports = reports;
        this.windows = windows;
    }

    private record Filter(
            String category,
            String source,
            Integer part,
            UUID topic,
            ResultsQueryWindow.Window window) {}

    private Filter filter(UUID user, ResultsReportQuery q, boolean defaultRange, boolean parts) {
        String cat = normalize(q.category(), CATEGORIES),
                source = normalize(q.sourceType(), SOURCES);
        if (parts && cat.isEmpty()) cat = "TOEIC";
        if (parts && !"TOEIC".equals(cat)) throw invalid("Part reports require category TOEIC.");
        if (q.partNumber() != null) {
            if (q.partNumber() < 1
                    || q.partNumber() > 7
                    || (!cat.isEmpty() && !"TOEIC".equals(cat)))
                throw invalid("partNumber must be 1 to 7 and category TOEIC.");
            cat = "TOEIC";
        }
        return new Filter(
                cat,
                source,
                q.partNumber(),
                q.topicId(),
                windows.resolve(user, q.from(), q.to(), q.timezone(), defaultRange));
    }

    private static String normalize(String raw, Set<String> allowed) {
        if (raw == null || raw.isBlank()) return "";
        String value = raw.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(value)) throw invalid("Unsupported report filter.");
        return value;
    }

    private static BusinessException invalid(String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, message);
    }

    private List<AggregateRow> aggregate(UUID user, Filter f) {
        return reports.aggregate(
                user,
                f.category(),
                f.source(),
                f.window().startInclusive(),
                f.window().endExclusive(),
                f.part() == null ? 0 : f.part(),
                f.topic() != null,
                f.topic() == null ? NIL : f.topic());
    }

    private static StatisticsCountsResponse counts(CountRow r) {
        return r == null
                ? StatisticsCountsResponse.of(0, 0, 0, 0, 0)
                : StatisticsCountsResponse.of(
                        r.getAttemptCount(),
                        r.getQuestionCount(),
                        r.getCorrectCount(),
                        r.getWrongCount(),
                        r.getUnansweredCount());
    }

    private static StatisticsCountsResponse kind(List<AggregateRow> rows, String kind) {
        return counts(rows.stream().filter(r -> kind.equals(r.getKind())).findFirst().orElse(null));
    }

    private static StatisticsPeriodResponse period(ResultsQueryWindow.Window w) {
        return new StatisticsPeriodResponse(
                w.from(), w.to(), w.timezone(), w.startInclusive(), w.endExclusive());
    }

    private static StatisticsFiltersResponse meta(Filter f) {
        return new StatisticsFiltersResponse(
                f.category().isEmpty() ? "ALL" : f.category(),
                f.source().isEmpty() ? null : f.source(),
                f.part(),
                f.topic());
    }

    @Override
    public StatisticsOverviewResponse overview(UUID user, ResultsReportQuery q) {
        Filter f = filter(user, q, true, false);
        var rows = aggregate(user, f);
        return new StatisticsOverviewResponse(
                period(f.window()),
                meta(f),
                "allocation",
                kind(rows, "TOTAL"),
                kind(rows, "LISTENING"),
                kind(rows, "READING"));
    }

    @Override
    public PartStatisticsResponse parts(UUID user, ResultsReportQuery q) {
        Filter f = filter(user, q, true, true);
        var rows = aggregate(user, f);
        var items =
                IntStream.rangeClosed(1, 7)
                        .mapToObj(
                                part -> {
                                    var c =
                                            counts(
                                                    rows.stream()
                                                            .filter(
                                                                    r ->
                                                                            "PART"
                                                                                            .equals(
                                                                                                    r
                                                                                                            .getKind())
                                                                                    && Objects
                                                                                            .equals(
                                                                                                    r
                                                                                                            .getPartNumber(),
                                                                                                    part))
                                                            .findFirst()
                                                            .orElse(null));
                                    return new PartStatisticsResponse.PartItem(
                                            part,
                                            c.attemptCount(),
                                            c.questionCount(),
                                            c.correctCount(),
                                            c.wrongCount(),
                                            c.unansweredCount(),
                                            c.accuracyPercent(),
                                            c.sampleSize(),
                                            c.insufficientData());
                                })
                        .toList();
        return new PartStatisticsResponse(period(f.window()), meta(f), "allocation", items);
    }

    @Override
    public List<TopicStatisticsResponse> topics(UUID user, ResultsReportQuery q, String view) {
        Filter f = filter(user, q, false, false);
        if (!Set.of("GRAMMAR", "VOCABULARY").contains(f.category())
                || q.partNumber() != null
                || !("allocation".equals(view) || "multi_label".equals(view)))
            throw invalid(
                    "Topic reports require GRAMMAR/VOCABULARY and allocation/multi_label view.");
        return reports
                .topics(
                        user,
                        f.category(),
                        f.source(),
                        f.window().startInclusive(),
                        f.window().endExclusive(),
                        0,
                        f.topic() != null,
                        f.topic() == null ? NIL : f.topic(),
                        "multi_label".equals(view))
                .stream()
                .map(
                        r -> {
                            var c = counts(r);
                            return new TopicStatisticsResponse(
                                    r.getTopicId(),
                                    c.attemptCount(),
                                    c.questionCount(),
                                    c.correctCount(),
                                    c.accuracyPercent(),
                                    view,
                                    c.wrongCount(),
                                    c.unansweredCount(),
                                    c.sampleSize(),
                                    c.insufficientData(),
                                    r.getTopicId() == null,
                                    period(f.window()));
                        })
                .toList();
    }

    @Override
    public StatisticsTrendsResponse trends(UUID user, ResultsReportQuery q, String granularity) {
        String grain = granularity == null ? "DAY" : granularity;
        if (!Set.of("DAY", "WEEK").contains(grain))
            throw invalid("granularity must be DAY or WEEK.");
        Filter f = filter(user, q, true, false);
        var w = f.window();
        var rows =
                reports.daily(
                        user,
                        f.category(),
                        f.source(),
                        w.startInclusive(),
                        w.endExclusive(),
                        f.part() == null ? 0 : f.part(),
                        f.topic() != null,
                        f.topic() == null ? NIL : f.topic(),
                        w.timezone());
        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        for (LocalDate day = w.from(); !day.isAfter(w.to()); day = day.plusDays(1))
            buckets.putIfAbsent(bucket(day, grain), new long[5]);
        long[] total = new long[5];
        rows.forEach(
                r -> {
                    long[] values = {
                        r.getAttemptCount(),
                        r.getQuestionCount(),
                        r.getCorrectCount(),
                        r.getWrongCount(),
                        r.getUnansweredCount()
                    };
                    long[] b = buckets.get(bucket(LocalDate.parse(r.getDay()), grain));
                    for (int i = 0; i < 5; i++) {
                        b[i] += values[i];
                        total[i] += values[i];
                    }
                });
        var points =
                buckets.entrySet().stream()
                        .map(
                                e -> {
                                    LocalDate start =
                                            e.getKey().isBefore(w.from()) ? w.from() : e.getKey();
                                    LocalDate end =
                                            "WEEK".equals(grain)
                                                    ? e.getKey().plusDays(6)
                                                    : e.getKey();
                                    if (end.isAfter(w.to())) end = w.to();
                                    var c = counts(e.getValue());
                                    return new StatisticsTrendsResponse.Point(
                                            start,
                                            end,
                                            c.attemptCount(),
                                            c.questionCount(),
                                            c.correctCount(),
                                            c.wrongCount(),
                                            c.unansweredCount(),
                                            c.accuracyPercent(),
                                            c.sampleSize(),
                                            c.insufficientData());
                                })
                        .toList();
        long days = ChronoUnit.DAYS.between(w.from(), w.to()) + 1;
        LocalDate previousFrom = w.from().minusDays(days), previousTo = w.from().minusDays(1);
        ZoneId zone = ZoneId.of(w.timezone());
        var previousWindow =
                new ResultsQueryWindow.Window(
                        previousFrom,
                        previousTo,
                        w.timezone(),
                        previousFrom.atStartOfDay(zone).toInstant(),
                        w.from().atStartOfDay(zone).toInstant());
        var previous =
                kind(
                        aggregate(
                                user,
                                new Filter(
                                        f.category(),
                                        f.source(),
                                        f.part(),
                                        f.topic(),
                                        previousWindow)),
                        "TOTAL");
        var current = counts(total);
        Integer delta =
                current.accuracyPercent() == null || previous.accuracyPercent() == null
                        ? null
                        : current.accuracyPercent() - previous.accuracyPercent();
        return new StatisticsTrendsResponse(
                period(w),
                meta(f),
                "allocation",
                grain,
                points,
                new StatisticsTrendsResponse.Comparison(
                        period(previousWindow), current, previous, delta));
    }

    private static LocalDate bucket(LocalDate day, String grain) {
        return "WEEK".equals(grain)
                ? day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                : day;
    }

    private static StatisticsCountsResponse counts(long[] c) {
        return StatisticsCountsResponse.of(c[0], c[1], c[2], c[3], c[4]);
    }
}
