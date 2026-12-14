package com.masterenglish.api.common.events;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.security.RoleCode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;

@Component
public class IdentityEvents {
    private final ModuleEvents events;

    IdentityEvents(ModuleEvents events) {
        this.events = events;
    }

    public UUID resolveContentAdmin(String email) {
        return events.request(reply -> new ResolveContentAdmin(email, reply));
    }

    public void verifyContentAdmin(UUID userId) {
        events.<Void>request(reply -> new VerifyContentAdmin(userId, reply));
    }

    public void verifyAndLockUser(UUID userId) {
        events.<Void>request(reply -> new LockUser(userId, reply));
    }

    public record ResolveContentAdmin(String email, EventReply<UUID> reply) {
        @Override
        public String toString() {
            return "ResolveContentAdmin";
        }
    }

    public record VerifyContentAdmin(UUID userId, EventReply<Void> reply) {}

    public record LockUser(UUID userId, EventReply<Void> reply) {}

    public void verifyContentAuthor(UUID userId) {
        events.<Void>request(reply -> new VerifyContentAuthor(userId, reply));
    }

    public record VerifyContentAuthor(UUID userId, EventReply<Void> reply) {}

    public boolean isSystemAdmin(UUID userId) {
        return events.request(reply -> new CheckSystemAdmin(userId, reply));
    }

    public record CheckSystemAdmin(UUID userId, EventReply<Boolean> reply) {}

    public PageResponse<UserView> findUsers(
            String search, RoleCode role, String status, Pageable pageable) {
        return events.request(reply -> new AdminFindUsers(search, role, status, pageable, reply));
    }

    public UserView getUserDetail(UUID id) {
        return events.request(reply -> new AdminGetUserDetail(id, reply));
    }

    public UserView updateUserRoles(UUID id, List<RoleCode> roles, UUID actorId) {
        return events.request(reply -> new AdminUpdateUserRoles(id, roles, actorId, reply));
    }

    public UserView lockUser(UUID id, String reason, Instant lockedUntil, UUID actorId) {
        return events.request(reply -> new AdminLockUser(id, reason, lockedUntil, actorId, reply));
    }

    public UserView unlockUser(UUID id, UUID actorId) {
        return events.request(reply -> new AdminUnlockUser(id, actorId, reply));
    }

    public void revokeSessions(UUID id, UUID actorId) {
        events.<Void>request(reply -> new AdminRevokeSessions(id, actorId, reply));
    }

    public long countTotalUsers() {
        return events.request(reply -> new AdminCountTotalUsers(reply));
    }

    public long countActiveUsers() {
        return events.request(reply -> new AdminCountActiveUsers(reply));
    }

    public UserAnalytics getUserAnalytics(int days) {
        return events.request(reply -> new AdminGetUserAnalytics(days, reply));
    }

    public record UserView(
            UUID id,
            String email,
            String displayName,
            String firstName,
            String lastName,
            String phone,
            String status,
            List<RoleCode> roles,
            int authVersion,
            int activeSessionsCount,
            Instant createdAt,
            Instant lastLoginAt,
            String lockReason,
            Instant lockedUntil) {}

    public record AdminFindUsers(
            String search,
            RoleCode role,
            String status,
            Pageable pageable,
            EventReply<PageResponse<UserView>> reply) {}

    public record AdminGetUserDetail(UUID id, EventReply<UserView> reply) {}

    public record AdminUpdateUserRoles(
            UUID id, List<RoleCode> roles, UUID actorId, EventReply<UserView> reply) {}

    public record AdminLockUser(
            UUID id,
            String reason,
            Instant lockedUntil,
            UUID actorId,
            EventReply<UserView> reply) {}

    public record AdminUnlockUser(UUID id, UUID actorId, EventReply<UserView> reply) {}

    public record AdminRevokeSessions(UUID id, UUID actorId, EventReply<Void> reply) {}

    public record AdminCountTotalUsers(EventReply<Long> reply) {}

    public record AdminCountActiveUsers(EventReply<Long> reply) {}

    public record LabelCount(String key, long count) {}

    public record DailyCount(String date, long count) {}

    public record UserAnalytics(
            long newUsersInPeriod,
            List<LabelCount> statusBreakdown,
            List<LabelCount> roleBreakdown,
            List<DailyCount> dailyRegistrations) {
        public UserAnalytics {
            statusBreakdown = List.copyOf(statusBreakdown);
            roleBreakdown = List.copyOf(roleBreakdown);
            dailyRegistrations = List.copyOf(dailyRegistrations);
        }
    }

    public record AdminGetUserAnalytics(int days, EventReply<UserAnalytics> reply) {}

    /** Emails of the given users that are ACTIVE; other users are absent from the result. */
    public Map<UUID, String> findActiveEmails(Set<UUID> userIds) {
        return events.request(reply -> new ActiveEmailsRequested(Set.copyOf(userIds), reply));
    }

    /** Email and display name of the given users, whatever their status. */
    public Map<UUID, UserLabel> findUserLabels(Set<UUID> userIds) {
        return events.request(reply -> new UserLabelsRequested(Set.copyOf(userIds), reply));
    }

    public record UserLabel(String email, String displayName) {}

    public record UserLabelsRequested(Set<UUID> userIds, EventReply<Map<UUID, UserLabel>> reply) {}

    /**
     * Verified ACTIVE learners (excluding CONTENT_ADMIN and SYSTEM_ADMIN) eligible for content
     * announcements (ADR-01, BR-01).
     */
    public Map<UUID, String> findActiveLearnerEmails(Set<UUID> userIds) {
        return events.request(
                reply -> new ActiveLearnerEmailsRequested(Set.copyOf(userIds), reply));
    }

    /** Daily-goal targets (email + configured daily minutes) for ACTIVE users with a goal. */
    public Map<UUID, DailyGoalTarget> findDailyGoalTargets(Set<UUID> userIds) {
        return events.request(reply -> new DailyGoalTargetsRequested(Set.copyOf(userIds), reply));
    }

    public record ActiveEmailsRequested(Set<UUID> userIds, EventReply<Map<UUID, String>> reply) {}

    public record ActiveLearnerEmailsRequested(
            Set<UUID> userIds, EventReply<Map<UUID, String>> reply) {}

    public record DailyGoalTarget(String email, int dailyMinutes) {}

    public record DailyGoalTargetsRequested(
            Set<UUID> userIds, EventReply<Map<UUID, DailyGoalTarget>> reply) {}

    /** Learner's current goal, or empty when none has been configured yet. */
    public Optional<LearningGoalView> findLearningGoal(UUID userId) {
        return events.request(reply -> new LearningGoalRequested(userId, reply));
    }

    public record LearningGoalView(
            short targetScore, int dailyMinutes, LocalDate targetDate, Instant updatedAt) {}

    public record LearningGoalRequested(
            UUID userId, EventReply<Optional<LearningGoalView>> reply) {}
}
