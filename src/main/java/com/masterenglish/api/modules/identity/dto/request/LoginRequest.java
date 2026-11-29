package com.masterenglish.api.modules.identity.dto.request;

import com.masterenglish.api.common.validation.Utf8ByteLength;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
        @NotBlank(message = "Email is required")
                @Email(message = "Invalid email format")
                @Size(max = 254, message = "Email must not exceed 254 characters")
                String email,
        @NotBlank(message = "Password is required")
                @Size(max = 256, message = "Password must not exceed 256 characters")
                @Utf8ByteLength(max = 72, message = "Password must not exceed 72 UTF-8 bytes")
                String password) {
    @Override
    public String toString() {
        return "LoginRequest[redacted]";
    }
}
