package com.masterenglish.api.modules.identity.service.impl;

import com.masterenglish.api.common.events.IdentityEvents;
import com.masterenglish.api.common.events.IdentityEvents.ActiveEmailsRequested;
import com.masterenglish.api.common.events.IdentityEvents.ActiveLearnerEmailsRequested;
import com.masterenglish.api.common.events.IdentityEvents.CheckSystemAdmin;
import com.masterenglish.api.common.events.IdentityEvents.DailyGoalTargetsRequested;
import com.masterenglish.api.common.events.IdentityEvents.LearningGoalRequested;
import com.masterenglish.api.common.events.IdentityEvents.LockUser;
import com.masterenglish.api.common.events.IdentityEvents.ResolveContentAdmin;
import com.masterenglish.api.common.events.IdentityEvents.VerifyContentAdmin;
import com.masterenglish.api.common.events.IdentityEvents.VerifyContentAuthor;
import com.masterenglish.api.modules.identity.service.UserLockService;
import com.masterenglish.api.modules.identity.service.UserService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class IdentityEventHandler {
    private final UserLockService users;
    private final UserService profiles;

    IdentityEventHandler(UserLockService users, UserService profiles) {
        this.users = users;
        this.profiles = profiles;
    }

    @EventListener
    void on(ActiveEmailsRequested event) {
        event.reply().complete(profiles.findActiveEmails(event.userIds()));
    }

    @EventListener
    void on(IdentityEvents.UserLabelsRequested event) {
        event.reply().complete(profiles.findUserLabels(event.userIds()));
    }

    @EventListener
    void on(LearningGoalRequested event) {
        event.reply().complete(profiles.findOptionalGoalByUserId(event.userId()));
    }

    @EventListener
    void on(ActiveLearnerEmailsRequested event) {
        event.reply().complete(profiles.findActiveLearnerEmails(event.userIds()));
    }

    @EventListener
    void on(DailyGoalTargetsRequested event) {
        event.reply().complete(profiles.findDailyGoalTargets(event.userIds()));
    }

    @EventListener
    void on(ResolveContentAdmin event) {
        event.reply().complete(users.resolveContentAdmin(event.email()));
    }

    @EventListener
    void on(VerifyContentAdmin event) {
        users.verifyContentAdmin(event.userId());
        event.reply().complete(null);
    }

    @EventListener
    void on(LockUser event) {
        users.verifyAndLockUser(event.userId());
        event.reply().complete(null);
    }

    @EventListener
    void on(CheckSystemAdmin event) {
        event.reply().complete(users.isSystemAdmin(event.userId()));
    }

    @EventListener
    void on(VerifyContentAuthor event) {
        users.verifyContentAuthor(event.userId());
        event.reply().complete(null);
    }
}
