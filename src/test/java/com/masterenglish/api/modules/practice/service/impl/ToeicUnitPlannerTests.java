package com.masterenglish.api.modules.practice.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.modules.practice.service.impl.ToeicUnitPlanner.Unit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class ToeicUnitPlannerTests {

    @Test
    void quotaSplitsEvenlyWithRemainderToLowerParts() {
        UUID req = UUID.fromString("11111111-1111-4111-8111-111111111111");
        List<Unit> units = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            units.add(new Unit(UUID.randomUUID(), false, 1, 1));
            units.add(new Unit(UUID.randomUUID(), false, 2, 1));
            units.add(new Unit(UUID.randomUUID(), false, 5, 1));
        }

        List<Unit> chosen = ToeicUnitPlanner.plan(req, 10, List.of(5, 1, 2), units);
        assertThat(chosen).hasSize(10);
        Map<Integer, Long> perPart =
                chosen.stream()
                        .collect(Collectors.groupingBy(Unit::partNumber, Collectors.counting()));
        assertThat(perPart).containsEntry(1, 4L).containsEntry(2, 3L).containsEntry(5, 3L);
    }

    @Test
    void neverSplitsGroups() {
        UUID req = UUID.fromString("22222222-2222-4222-8222-222222222222");
        List<Unit> units =
                List.of(
                        new Unit(
                                UUID.fromString("00000000-0000-4000-8000-000000000001"),
                                true,
                                3,
                                3),
                        new Unit(
                                UUID.fromString("00000000-0000-4000-8000-000000000002"),
                                true,
                                3,
                                3),
                        new Unit(
                                UUID.fromString("00000000-0000-4000-8000-000000000003"),
                                true,
                                6,
                                4));

        List<Unit> chosen = ToeicUnitPlanner.plan(req, 10, List.of(3, 6), units);
        int sum = chosen.stream().mapToInt(Unit::size).sum();
        assertThat(sum).isEqualTo(10);
        assertThat(chosen).hasSize(3);
        assertThat(chosen).allSatisfy(u -> assertThat(u.grouped()).isTrue());
        assertThat(chosen.stream().map(Unit::unitId).distinct().count()).isEqualTo(chosen.size());
    }

    @Test
    void sameInputSameOutput() {
        UUID req = UUID.fromString("33333333-3333-4333-8333-333333333333");
        List<Unit> units = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            units.add(new Unit(UUID.randomUUID(), false, 5, 1));
        }

        List<Unit> a = ToeicUnitPlanner.plan(req, 7, List.of(5), units);
        List<Unit> reversed = new ArrayList<>(units);
        java.util.Collections.reverse(reversed);
        List<Unit> b = ToeicUnitPlanner.plan(req, 7, List.of(5), reversed);

        assertThat(a).isEqualTo(b);
    }

    @Test
    void differentRequestIdDifferentOrder() {
        List<Unit> units = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            units.add(new Unit(UUID.randomUUID(), false, 5, 1));
        }

        List<Unit> a =
                ToeicUnitPlanner.plan(
                        UUID.fromString("44444444-4444-4444-8444-444444444444"),
                        10,
                        List.of(5),
                        units);
        List<Unit> b =
                ToeicUnitPlanner.plan(
                        UUID.fromString("55555555-5555-4555-8555-555555555555"),
                        10,
                        List.of(5),
                        units);

        assertThat(a).isNotEqualTo(b);
    }

    @Test
    void indivisibleCountReportsMaxPlaceable() {
        UUID req = UUID.fromString("66666666-6666-4666-8666-666666666666");
        List<Unit> units =
                List.of(
                        new Unit(UUID.randomUUID(), true, 3, 3),
                        new Unit(UUID.randomUUID(), true, 3, 3),
                        new Unit(UUID.randomUUID(), true, 3, 3),
                        new Unit(UUID.randomUUID(), true, 3, 3));

        assertThatThrownBy(() -> ToeicUnitPlanner.plan(req, 10, List.of(3), units))
                .isInstanceOf(BusinessException.class)
                .satisfies(
                        ex -> {
                            BusinessException be = (BusinessException) ex;
                            assertThat(be.getErrorCode())
                                    .isEqualTo(ErrorCode.INSUFFICIENT_QUESTIONS);
                            assertThat(be.getDetails())
                                    .containsEntry("requestedCount", 10)
                                    .containsEntry("availableCount", 9);
                        });
    }

    @Test
    void fillsRemainderAcrossParts() {
        UUID req = UUID.fromString("77777777-7777-4777-8777-777777777777");
        List<Unit> units = new ArrayList<>();
        // Part 1 only has 1 question (quota 4), Part 5 has 8 questions (quota 3) -> Round 2 fills 3
        // from Part 5
        units.add(new Unit(UUID.randomUUID(), false, 1, 1));
        for (int i = 0; i < 8; i++) {
            units.add(new Unit(UUID.randomUUID(), false, 5, 1));
        }

        List<Unit> chosen = ToeicUnitPlanner.plan(req, 7, List.of(1, 5), units);
        assertThat(chosen.stream().mapToInt(Unit::size).sum()).isEqualTo(7);
        assertThat(chosen.stream().filter(u -> u.partNumber() == 1).count()).isEqualTo(1);
        assertThat(chosen.stream().filter(u -> u.partNumber() == 5).count()).isEqualTo(6);
    }

    @Test
    void outputOrderedByPartThenKey() {
        UUID req = UUID.fromString("88888888-8888-4888-8888-888888888888");
        List<Unit> units =
                List.of(
                        new Unit(UUID.randomUUID(), false, 5, 1),
                        new Unit(UUID.randomUUID(), false, 5, 1),
                        new Unit(UUID.randomUUID(), false, 1, 1),
                        new Unit(UUID.randomUUID(), false, 1, 1),
                        new Unit(UUID.randomUUID(), false, 2, 1),
                        new Unit(UUID.randomUUID(), false, 2, 1));

        List<Unit> chosen = ToeicUnitPlanner.plan(req, 6, List.of(5, 2, 1), units);
        assertThat(chosen.stream().map(Unit::partNumber).toList())
                .containsExactly(1, 1, 2, 2, 5, 5);
        for (int i = 1; i < chosen.size(); i++) {
            Unit prev = chosen.get(i - 1);
            Unit cur = chosen.get(i);
            if (prev.partNumber() == cur.partNumber()) {
                String k1 = SelectionPlanner.orderKey(req, prev.unitId());
                String k2 = SelectionPlanner.orderKey(req, cur.unitId());
                assertThat(k1).isLessThanOrEqualTo(k2);
            }
        }
    }
}
