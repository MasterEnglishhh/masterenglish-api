package com.masterenglish.api.modules.practice.controller;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.pagination.PageRequestUtils;
import com.masterenglish.api.modules.practice.dto.request.PracticeSetQuery;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetDetailResponse;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetSummaryResponse;
import com.masterenglish.api.modules.practice.service.PracticeCatalogService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/practice-sets")
@PreAuthorize("hasRole('LEARNER')")
public class PracticeSetController {

    private final PracticeCatalogService catalogService;

    public PracticeSetController(PracticeCatalogService catalogService) {
        this.catalogService = catalogService;
    }

    @GetMapping
    public PageResponse<PracticeSetSummaryResponse> list(
            @Valid @ModelAttribute PracticeSetQuery query,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        Pageable pageable = PageRequestUtils.of(page, size);
        return catalogService.list(query, pageable);
    }

    @GetMapping("/{practiceSetId}")
    public PracticeSetDetailResponse get(@PathVariable UUID practiceSetId) {
        return catalogService.get(practiceSetId);
    }
}
