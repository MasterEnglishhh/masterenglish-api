package com.masterenglish.api.modules.learning.controller;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import com.masterenglish.api.modules.learning.dto.request.MistakeQuery;
import com.masterenglish.api.modules.learning.dto.response.MistakeResponse;
import com.masterenglish.api.modules.learning.service.MistakeService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/learning/mistakes")
@PreAuthorize("hasRole('LEARNER')")
public class MistakeController {
    private final MistakeService mistakes;

    public MistakeController(MistakeService mistakes) {
        this.mistakes = mistakes;
    }

    @GetMapping
    public PageResponse<MistakeResponse> list(
            @CurrentUser AuthenticatedUser user, @ModelAttribute MistakeQuery query) {
        return mistakes.list(user.getId(), query);
    }
}
