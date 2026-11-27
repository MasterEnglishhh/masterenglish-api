package com.masterenglish.api.modules.practice.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Deterministic DYNAMIC TOEIC unit selection (brief T2 §3.M4, Algorithm TU). Never splits groups;
 * orders output by Part ascending, then SHA-256(requestId || unitId).
 */
final class ToeicUnitPlanner {

    record Unit(UUID unitId, boolean grouped, int partNumber, int size) {}

    private record KeyedUnit(String key, Unit unit) {}

    private static final Comparator<KeyedUnit> BY_KEY =
            Comparator.comparing(KeyedUnit::key).thenComparing(k -> k.unit().unitId().toString());

    private ToeicUnitPlanner() {}

    static List<Unit> plan(
            UUID requestId,
            int questionCount,
            Collection<Integer> partNumbers,
            Collection<Unit> candidates) {
        if (questionCount < 1 || questionCount > 200) {
            throw new IllegalArgumentException("questionCount must be between 1 and 200");
        }
        List<Integer> parts = new ArrayList<>(new TreeSet<>(partNumbers));
        if (parts.isEmpty()) {
            throw new IllegalArgumentException("partNumbers must not be empty");
        }

        Set<Integer> allowedParts = Set.copyOf(parts);
        Set<UUID> seen = new HashSet<>();
        Map<Integer, List<KeyedUnit>> byPart = new LinkedHashMap<>();
        for (int p : parts) {
            byPart.put(p, new ArrayList<>());
        }

        int totalEligibleUnits = 0;
        for (Unit u : candidates) {
            if (!seen.add(u.unitId())) {
                throw new IllegalArgumentException("Duplicate unitId: " + u.unitId());
            }
            if (u.size() < 1 || !allowedParts.contains(u.partNumber())) {
                continue;
            }
            byPart.get(u.partNumber())
                    .add(new KeyedUnit(SelectionPlanner.orderKey(requestId, u.unitId()), u));
            totalEligibleUnits++;
        }

        if (totalEligibleUnits == 0) {
            throw new BusinessException(
                    ErrorCode.NO_ELIGIBLE_QUESTIONS,
                    "No eligible questions.",
                    Map.of("requestedCount", questionCount, "availableCount", 0));
        }

        int numParts = parts.size();
        int baseQuota = questionCount / numParts;
        int extra = questionCount % numParts;

        List<KeyedUnit> chosen = new ArrayList<>();
        Set<UUID> chosenIds = new HashSet<>();
        int totalPicked = 0;

        // Round 1: per-part quotas in ascending part order
        for (int i = 0; i < numParts; i++) {
            int part = parts.get(i);
            int remainingQuota = baseQuota + (i < extra ? 1 : 0);
            List<KeyedUnit> partUnits = byPart.get(part);
            partUnits.sort(BY_KEY);
            for (KeyedUnit ku : partUnits) {
                if (ku.unit().size() <= remainingQuota) {
                    chosen.add(ku);
                    chosenIds.add(ku.unit().unitId());
                    remainingQuota -= ku.unit().size();
                    totalPicked += ku.unit().size();
                }
            }
        }

        // Round 2: fill remainder across all parts ordered by key
        int remainder = questionCount - totalPicked;
        if (remainder > 0) {
            List<KeyedUnit> leftover = new ArrayList<>();
            for (List<KeyedUnit> list : byPart.values()) {
                for (KeyedUnit ku : list) {
                    if (!chosenIds.contains(ku.unit().unitId())) {
                        leftover.add(ku);
                    }
                }
            }
            leftover.sort(BY_KEY);
            for (KeyedUnit ku : leftover) {
                if (ku.unit().size() <= remainder) {
                    chosen.add(ku);
                    chosenIds.add(ku.unit().unitId());
                    remainder -= ku.unit().size();
                    totalPicked += ku.unit().size();
                }
            }
        }

        if (totalPicked < questionCount) {
            throw new BusinessException(
                    ErrorCode.INSUFFICIENT_QUESTIONS,
                    "Not enough eligible questions.",
                    Map.of("requestedCount", questionCount, "availableCount", totalPicked));
        }

        chosen.sort(
                Comparator.comparingInt((KeyedUnit ku) -> ku.unit().partNumber())
                        .thenComparing(BY_KEY));
        return chosen.stream().map(KeyedUnit::unit).toList();
    }
}
