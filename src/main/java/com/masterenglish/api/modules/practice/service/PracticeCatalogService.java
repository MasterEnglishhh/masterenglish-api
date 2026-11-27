package com.masterenglish.api.modules.practice.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.modules.practice.dto.request.PracticeSetQuery;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetDetailResponse;
import com.masterenglish.api.modules.practice.dto.response.PracticeSetSummaryResponse;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface PracticeCatalogService {

    PageResponse<PracticeSetSummaryResponse> list(PracticeSetQuery query, Pageable pageable);

    PracticeSetDetailResponse get(UUID practiceSetId);
}
