package com.masterenglish.api.modules.practice.service.impl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.modules.practice.dto.request.PracticeSetQuery;
import com.masterenglish.api.modules.practice.dto.response.PartBreakdownResponse;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetDetailResponse;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetSummaryResponse;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository.CatalogDetailRow;
import com.masterenglish.api.modules.practice.repository.PracticeSetRepository.CatalogSummaryRow;
import com.masterenglish.api.modules.practice.service.PracticeCatalogService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PracticeCatalogServiceImpl implements PracticeCatalogService {

    private final PracticeSetRepository practiceSets;
    private final ObjectMapper objectMapper;

    public PracticeCatalogServiceImpl(
            PracticeSetRepository practiceSets, ObjectMapper objectMapper) {
        this.practiceSets = practiceSets;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<PracticeSetSummaryResponse> list(
            PracticeSetQuery query, Pageable pageable) {
        String partMode;
        Integer partNumber = query.partNumber();
        if (partNumber == null) {
            partMode = "ANY";
        } else if (partNumber == 0) {
            partMode = "MULTI";
        } else {
            partMode = "EXACT";
        }

        String pattern = toSearchPattern(query.q());
        Page<CatalogSummaryRow> page =
                practiceSets.findCatalogPage(
                        query.category(),
                        partMode,
                        partNumber,
                        query.difficulty(),
                        pattern,
                        query.deckId(),
                        pageable);
        return new PageResponse<>(
                page.getContent().stream().map(PracticeCatalogServiceImpl::toSummary).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.hasNext());
    }

    @Override
    @Transactional(readOnly = true)
    public PracticeSetDetailResponse get(UUID practiceSetId) {
        CatalogDetailRow row =
                practiceSets
                        .findVisibleById(practiceSetId)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND,
                                                "Practice set not found."));
        List<PartBreakdownResponse> breakdown = buildPartBreakdown(row);
        return new PracticeSetDetailResponse(
                row.getId(),
                row.getCategory(),
                row.getTitle(),
                row.getDescription(),
                row.getPartNumber(),
                row.getDifficulty(),
                row.getSelectionMode(),
                row.getQuestionCount(),
                row.getGroupCount(),
                row.getTimeLimitSeconds(),
                breakdown);
    }

    private List<PartBreakdownResponse> buildPartBreakdown(CatalogDetailRow row) {
        if (!"TOEIC".equals(row.getCategory())) {
            return List.of();
        }
        if ("FIXED".equals(row.getSelectionMode())) {
            return practiceSets.findPartBreakdown(row.getId()).stream()
                    .map(
                            b -> {
                                ToeicPart part = ToeicPart.of(b.getPartNumber());
                                return new PartBreakdownResponse(
                                        part.number(),
                                        part.section(),
                                        part.titleVi(),
                                        part.descriptionVi(),
                                        b.getQuestionCount(),
                                        b.getGroupCount());
                            })
                    .toList();
        }
        return parseDynamicPartBreakdown(row.getSelectionConfig());
    }

    private List<PartBreakdownResponse> parseDynamicPartBreakdown(String selectionConfig) {
        if (selectionConfig == null || selectionConfig.isBlank()) {
            return List.of();
        }
        try {
            JsonNode root = objectMapper.readTree(selectionConfig);
            JsonNode parts = root.path("partNumbers");
            if (!parts.isArray()) {
                return List.of();
            }
            Set<Integer> sorted = new TreeSet<>();
            for (JsonNode p : parts) {
                if (p.isInt()) {
                    sorted.add(p.asInt());
                }
            }
            List<PartBreakdownResponse> out = new ArrayList<>(sorted.size());
            for (int num : sorted) {
                ToeicPart part = ToeicPart.of(num);
                out.add(
                        new PartBreakdownResponse(
                                part.number(),
                                part.section(),
                                part.titleVi(),
                                part.descriptionVi(),
                                null,
                                null));
            }
            return out;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Malformed practice set selection_config", e);
        }
    }

    private static PracticeSetSummaryResponse toSummary(CatalogSummaryRow row) {
        return new PracticeSetSummaryResponse(
                row.getId(),
                row.getCategory(),
                row.getTitle(),
                row.getPartNumber(),
                row.getDifficulty(),
                row.getSelectionMode(),
                row.getQuestionCount(),
                row.getGroupCount(),
                row.getTimeLimitSeconds());
    }

    private static String toSearchPattern(String q) {
        if (q == null) {
            return null;
        }
        String trimmed = q.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        String escaped = trimmed.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
