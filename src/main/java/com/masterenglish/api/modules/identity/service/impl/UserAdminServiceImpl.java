package com.masterenglish.api.modules.identity.service.impl;

import com.masterenglish.api.common.api.PageResponse;
import com.masterenglish.api.common.api.SearchPatterns;
import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.common.events.IdentityEvents.DailyCount;
import com.masterenglish.api.common.events.IdentityEvents.LabelCount;
import com.masterenglish.api.common.events.IdentityEvents.UserAnalytics;
import com.masterenglish.api.common.events.IdentityEvents.UserView;
import com.masterenglish.api.common.security.RoleCode;
import com.masterenglish.api.modules.identity.entity.RevokeReason;
import com.masterenglish.api.modules.identity.entity.Role;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.entity.UserStatus;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.RoleRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.identity.service.UserAdminService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserAdminServiceImpl implements UserAdminService {

    private final UserRepository userRepository;
    private final AuthSessionRepository sessionRepository;
    private final RoleRepository roleRepository;

    public UserAdminServiceImpl(
            UserRepository userRepository,
            AuthSessionRepository sessionRepository,
            RoleRepository roleRepository) {
        this.userRepository =
                Objects.requireNonNull(userRepository, "userRepository must not be null");
        this.sessionRepository =
                Objects.requireNonNull(sessionRepository, "sessionRepository must not be null");
        this.roleRepository =
                Objects.requireNonNull(roleRepository, "roleRepository must not be null");
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<UserView> findUsers(
            String search, RoleCode role, String status, Pageable pageable) {
        String cleanSearch = search == null || search.isBlank() ? null : search.trim();
        UserStatus statusEnum = null;
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            try {
                statusEnum = UserStatus.valueOf(status.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
            }
        }
        String searchPattern = SearchPatterns.lowerContainsPattern(cleanSearch);
        Page<User> usersPage =
                userRepository.findAdminUsers(searchPattern, role, statusEnum, pageable);

        Instant now = Instant.now();
        List<UUID> userIds = usersPage.getContent().stream().map(User::getId).toList();
        Map<UUID, Integer> activeSessionCounts = new HashMap<>();
        Map<UUID, Instant> lastLogins = lastLogins(userIds);
        Map<UUID, List<RoleCode>> rolesByUser = new HashMap<>();
        if (!userIds.isEmpty()) {
            List<Object[]> counts = sessionRepository.countActiveSessionsForUsers(userIds, now);
            for (Object[] row : counts) {
                UUID uId = (UUID) row[0];
                long c = (Long) row[1];
                activeSessionCounts.put(uId, (int) c);
            }
            for (Object[] row : userRepository.findRoleCodesForUsers(userIds)) {
                UUID uId = (UUID) row[0];
                RoleCode roleCode = (RoleCode) row[1];
                rolesByUser
                        .computeIfAbsent(uId, ignored -> new java.util.ArrayList<>())
                        .add(roleCode);
            }
        }

        List<UserView> dtos =
                usersPage.getContent().stream()
                        .map(
                                u ->
                                        userView(
                                                u,
                                                rolesByUser.get(u.getId()),
                                                activeSessionCounts.getOrDefault(u.getId(), 0),
                                                u.getStatus() == UserStatus.LOCKED
                                                        ? "Khóa quản trị"
                                                        : null,
                                                lastLogins.get(u.getId())))
                        .toList();

        return new PageResponse<>(
                dtos,
                usersPage.getNumber(),
                usersPage.getSize(),
                usersPage.getTotalElements(),
                usersPage.getTotalPages(),
                usersPage.hasNext());
    }

    @Override
    @Transactional(readOnly = true)
    public UserView getUserDetail(UUID id) {
        User user =
                userRepository
                        .findById(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
        int activeSessions = (int) sessionRepository.countActiveSessions(id, Instant.now());
        return userView(user, activeSessions, null, lastLogin(id));
    }

    @Override
    @Transactional
    public UserView updateUserRoles(UUID id, List<RoleCode> roles, UUID actorId) {
        Objects.requireNonNull(roles, "roles must not be null");
        if (roles.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "A user must retain at least one role.");
        }

        User user =
                userRepository
                        .findByIdForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
        if (actorId != null
                && actorId.equals(id)
                && user.getUserRoles().stream()
                        .anyMatch(ur -> ur.getRole().getCode() == RoleCode.SYSTEM_ADMIN)
                && !roles.contains(RoleCode.SYSTEM_ADMIN)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR,
                    "Quản trị viên hệ thống không thể tự gỡ vai trò SYSTEM_ADMIN của chính mình.");
        }

        List<Role> targetRoles =
                roles.stream()
                        .map(
                                code ->
                                        roleRepository
                                                .findByCode(code)
                                                .orElseThrow(
                                                        () ->
                                                                new BusinessException(
                                                                        ErrorCode.VALIDATION_ERROR,
                                                                        "Unknown role: " + code)))
                        .toList();

        int previousAuthVersion = user.getAuthVersion();
        // Add new roles
        for (Role r : targetRoles) {
            user.addRole(r);
        }

        // Remove unselected roles
        List<RoleCode> currentCodes =
                user.getUserRoles().stream().map(ur -> ur.getRole().getCode()).toList();
        for (RoleCode code : currentCodes) {
            if (!roles.contains(code)) {
                user.removeRole(code);
            }
        }
        if (user.getAuthVersion() == previousAuthVersion) {
            user.invalidateAuthentication();
        }
        sessionRepository.revokeAllActiveSessions(id, RevokeReason.ROLE_CHANGE, Instant.now());
        User saved = userRepository.saveAndFlush(user);
        return userView(saved, 0, null, lastLogin(id));
    }

    @Override
    @Transactional
    public UserView lockUser(UUID id, String reason, Instant lockedUntil, UUID actorId) {
        if (actorId != null && actorId.equals(id)) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_ERROR, "Không thể tự khóa tài khoản của chính mình.");
        }
        User user =
                userRepository
                        .findByIdForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
        Instant until = lockedUntil != null ? lockedUntil : Instant.parse("2099-12-31T23:59:59Z");
        user.lock(until);
        sessionRepository.revokeAllActiveSessions(id, RevokeReason.ACCOUNT_LOCKED, Instant.now());
        User saved = userRepository.saveAndFlush(user);
        return userView(saved, 0, reason, lastLogin(id));
    }

    @Override
    @Transactional
    public UserView unlockUser(UUID id, UUID actorId) {
        User user =
                userRepository
                        .findByIdForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
        user.unlock();
        User saved = userRepository.saveAndFlush(user);
        int activeSessions = (int) sessionRepository.countActiveSessions(id, Instant.now());
        return userView(saved, activeSessions, null, lastLogin(id));
    }

    @Override
    @Transactional
    public void revokeSessions(UUID id, UUID actorId) {
        User user =
                userRepository
                        .findByIdForUpdate(id)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.RESOURCE_NOT_FOUND, "User not found"));
        user.invalidateAuthentication();
        sessionRepository.revokeAllActiveSessions(id, RevokeReason.SECURITY, Instant.now());
        userRepository.save(user);
    }

    @Override
    @Transactional(readOnly = true)
    public long countTotalUsers() {
        return userRepository.count();
    }

    @Override
    @Transactional(readOnly = true)
    public long countActiveUsers() {
        return userRepository.countByStatus(UserStatus.ACTIVE);
    }

    @Override
    @Transactional(readOnly = true)
    public UserAnalytics getUserAnalytics(int days) {
        int clampedDays = Math.max(7, Math.min(days, 90));
        ZoneId vnZone = ZoneId.of("Asia/Ho_Chi_Minh");
        LocalDate today = LocalDate.now(vnZone);
        LocalDate startDay = today.minusDays(clampedDays - 1L);
        Instant since = startDay.atStartOfDay(vnZone).toInstant();

        List<LabelCount> statusBreakdown =
                userRepository.countUsersByStatus().stream()
                        .map(row -> new LabelCount(row.getKey(), row.getCount()))
                        .toList();

        List<LabelCount> roleBreakdown =
                userRepository.countUsersByRole().stream()
                        .map(row -> new LabelCount(row.getKey(), row.getCount()))
                        .toList();

        Map<String, Long> dailyCounts = new HashMap<>();
        for (UserRepository.KeyCountRow row : userRepository.countDailyRegistrations(since)) {
            if (row.getKey() != null) {
                dailyCounts.put(row.getKey(), row.getCount());
            }
        }

        List<DailyCount> dailyRegistrations = new ArrayList<>(clampedDays);
        long newUsersInPeriod = 0;
        for (int i = 0; i < clampedDays; i++) {
            String dateKey = startDay.plusDays(i).toString();
            long count = dailyCounts.getOrDefault(dateKey, 0L);
            newUsersInPeriod += count;
            dailyRegistrations.add(new DailyCount(dateKey, count));
        }

        return new UserAnalytics(
                newUsersInPeriod, statusBreakdown, roleBreakdown, dailyRegistrations);
    }

    private Instant lastLogin(UUID userId) {
        return lastLogins(List.of(userId)).get(userId);
    }

    private Map<UUID, Instant> lastLogins(List<UUID> userIds) {
        Map<UUID, Instant> result = new HashMap<>();
        if (!userIds.isEmpty()) {
            for (Object[] row : sessionRepository.findLastLoginForUsers(userIds)) {
                result.put((UUID) row[0], (Instant) row[1]);
            }
        }
        return result;
    }

    private static UserView userView(
            User user, int activeSessionsCount, String lockReason, Instant lastLoginAt) {
        return userView(user, null, activeSessionsCount, lockReason, lastLoginAt);
    }

    private static UserView userView(
            User user,
            List<RoleCode> preloadedRoles,
            int activeSessionsCount,
            String lockReason,
            Instant lastLoginAt) {
        Objects.requireNonNull(user, "user must not be null");
        List<RoleCode> roles =
                preloadedRoles != null
                        ? preloadedRoles.stream().sorted().toList()
                        : user.getUserRoles().stream()
                                .map(ur -> ur.getRole().getCode())
                                .sorted()
                                .toList();
        return new UserView(
                user.getId(),
                user.getEmail(),
                user.getDisplayName(),
                user.getFirstName(),
                user.getLastName(),
                user.getPhone(),
                user.getStatus().name(),
                roles,
                user.getAuthVersion(),
                activeSessionsCount,
                user.getCreatedAt(),
                lastLoginAt,
                lockReason,
                user.getLockedUntil());
    }
}
