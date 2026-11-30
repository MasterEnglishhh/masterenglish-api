package com.masterenglish.api.modules.learning.service;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.modules.learning.dto.request.MistakeQuery;
import com.masterenglish.api.modules.learning.dto.response.MistakeResponse;
import java.util.UUID;

public interface MistakeService {
    PageResponse<MistakeResponse> list(UUID userId, MistakeQuery query);
}
