package com.masterenglish.api.modules.identity.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record DeactivateAccountRequest(
        @NotBlank(message = "Vui lòng nhập mật khẩu hiện tại.")
                @Size(max = 128, message = "Mật khẩu không hợp lệ.")
                String currentPassword) {}
