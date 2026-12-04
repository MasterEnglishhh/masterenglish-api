package com.masterenglish.api.modules.admin.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

/** Các trường phẳng là nghĩa đầu tiên; {@code extraSenses} là nghĩa thứ 2 trở đi. */
public record CreateWordDraftRequest(
        @NotBlank String lemma,
        @NotBlank String partOfSpeech,
        @NotBlank String cefrLevel,
        @NotBlank String meaningVi,
        String definitionEn,
        String ipa,
        List<String> examplesEn,
        List<String> examplesVi,
        UUID sourceId,
        String changeSummary,
        @Valid @Size(max = 19) List<@Valid ExtraSense> extraSenses) {

    public record ExtraSense(
            @NotBlank String partOfSpeech,
            @NotBlank String cefrLevel,
            @NotBlank String meaningVi,
            String definitionEn,
            List<String> examplesEn,
            List<String> examplesVi) {}
}
