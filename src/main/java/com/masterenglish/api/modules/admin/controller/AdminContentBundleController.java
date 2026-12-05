package com.masterenglish.api.modules.admin.controller;

import com.masterenglish.api.common.events.ContentEvents;
import com.masterenglish.api.common.security.AuthenticatedUser;
import com.masterenglish.api.common.security.CurrentUser;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Thao tác trên cả bộ đề: mọi câu, nhóm và chính bộ đề. */
@RestController
@RequestMapping("/api/v1/admin/content/practice-sets/{id}/bundle")
@PreAuthorize("hasRole('CONTENT_ADMIN') or hasRole('SYSTEM_ADMIN')")
public class AdminContentBundleController {

    private final ContentEvents contentEvents;

    public AdminContentBundleController(ContentEvents contentEvents) {
        this.contentEvents = contentEvents;
    }

    @PostMapping("/submit")
    public ContentEvents.BundleResult submit(
            @PathVariable UUID id, @CurrentUser AuthenticatedUser currentUser) {
        return contentEvents.submitBundle(id, currentUser.getId());
    }

    @PostMapping("/publish")
    public ContentEvents.BundleResult publish(
            @PathVariable UUID id, @CurrentUser AuthenticatedUser currentUser) {
        return contentEvents.publishBundle(id, currentUser.getId());
    }
}
