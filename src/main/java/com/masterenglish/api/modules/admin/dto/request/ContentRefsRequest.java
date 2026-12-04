package com.masterenglish.api.modules.admin.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Set;
import java.util.UUID;

/** Id cần tra tên cho màn duyệt; tối đa 300 (một bộ đề đủ 200 câu kèm nhóm). */
public record ContentRefsRequest(@NotNull @Size(max = 300) Set<@NotNull UUID> ids) {}
