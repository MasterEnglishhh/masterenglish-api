package com.masterenglish.api.modules.admin.dto.request;

import com.masterenglish.api.common.validation.NoHtml;
import jakarta.validation.constraints.Size;

public record ReviewDecisionRequest(@Size(max = 1000) @NoHtml String reviewNote) {}
