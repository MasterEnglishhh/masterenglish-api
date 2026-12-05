package com.masterenglish.api.modules.identity.dto.request;

import com.masterenglish.api.common.validation.NoHtml;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @NotBlank @NoHtml @Size(max = 30) String firstName,
        @NotBlank @NoHtml @Size(max = 30) String lastName,
        @Size(max = 30)
                @Pattern(
                        regexp = "^(\\+?[0-9][0-9 .-]{6,28}[0-9])?$",
                        message = "Invalid phone format")
                String phone) {
    public UpdateProfileRequest {
        firstName = firstName == null ? null : firstName.strip();
        lastName = lastName == null ? null : lastName.strip();
        phone = phone == null || phone.isBlank() ? null : phone.strip();
    }
}
