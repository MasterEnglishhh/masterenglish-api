package com.masterenglish.api.modules.identity.repository;

import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.entity.UserStatus;
import com.masterenglish.api.modules.identity.repository.fragment.PasswordResetOperations;
import com.masterenglish.api.modules.identity.repository.fragment.RegistrationOperations;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository
        extends JpaRepository<User, UUID>, RegistrationOperations, PasswordResetOperations {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE u.id = :id")
    Optional<User> findByIdForUpdate(@Param("id") UUID id);

    @Override
    @EntityGraph(attributePaths = {"userRoles", "userRoles.role"})
    Optional<User> findById(UUID id);

    @EntityGraph(attributePaths = {"userRoles", "userRoles.role"})
    List<User> findAllByIdInAndStatus(Collection<UUID> ids, UserStatus status);

    @Query(
            """
            SELECT u FROM User u
            WHERE u.id IN :ids
              AND u.status = com.masterenglish.api.modules.identity.entity.UserStatus.ACTIVE
              AND u.emailVerifiedAt IS NOT NULL
              AND EXISTS (
                    SELECT 1 FROM UserRole ur
                    WHERE ur.user = u
                      AND ur.role.code = com.masterenglish.api.common.security.RoleCode.LEARNER
              )
              AND NOT EXISTS (
                    SELECT 1 FROM UserRole adminRole
                    WHERE adminRole.user = u
                      AND adminRole.role.code IN (
                          com.masterenglish.api.common.security.RoleCode.CONTENT_ADMIN,
                          com.masterenglish.api.common.security.RoleCode.SYSTEM_ADMIN
                      )
              )
            """)
    List<User> findEligibleLearnersExcludingAdmins(@Param("ids") Collection<UUID> ids);

    @Query("select u from User u where lower(u.email) = lower(:email)")
    Optional<User> findForAuthenticationByEmail(@Param("email") String email);

    @Query("select u.id from User u where lower(u.email) = lower(:email)")
    Optional<UUID> findIdByEmailIgnoreCase(@Param("email") String email);

    @Query("select (count(u) > 0) from User u where lower(u.email) = lower(:email)")
    boolean existsByEmailIgnoreCase(@Param("email") String email);

    @Query(
            value =
                    """
            SELECT u FROM User u
            WHERE (:status IS NULL OR u.status = :status)
              AND (:roleCode IS NULL OR EXISTS (
                    SELECT 1 FROM UserRole ur2
                    WHERE ur2.user = u AND ur2.role.code = :roleCode
              ))
              AND (:searchPattern IS NULL OR LOWER(u.email) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(CONCAT(COALESCE(u.lastName, ''), ' ', COALESCE(u.firstName, ''))) LIKE :searchPattern ESCAPE '\\')
            """,
            countQuery =
                    """
            SELECT count(DISTINCT u) FROM User u
            WHERE (:status IS NULL OR u.status = :status)
              AND (:roleCode IS NULL OR EXISTS (
                    SELECT 1 FROM UserRole ur2
                    WHERE ur2.user = u AND ur2.role.code = :roleCode
              ))
              AND (:searchPattern IS NULL OR LOWER(u.email) LIKE :searchPattern ESCAPE '\\'
                   OR LOWER(CONCAT(COALESCE(u.lastName, ''), ' ', COALESCE(u.firstName, ''))) LIKE :searchPattern ESCAPE '\\')
            """)
    org.springframework.data.domain.Page<User> findAdminUsers(
            @Param("searchPattern") String searchPattern,
            @Param("roleCode") com.masterenglish.api.common.security.RoleCode roleCode,
            @Param("status") com.masterenglish.api.modules.identity.entity.UserStatus status,
            org.springframework.data.domain.Pageable pageable);

    long countByStatus(UserStatus status);

    @Query(
            "SELECT ur.user.id, ur.role.code FROM UserRole ur WHERE ur.user.id IN :userIds ORDER BY ur.role.code")
    List<Object[]> findRoleCodesForUsers(@Param("userIds") Collection<UUID> userIds);

    interface KeyCountRow {
        String getKey();

        long getCount();
    }

    @Query(
            value =
                    "SELECT status AS key, count(*) AS count FROM users GROUP BY status ORDER BY count DESC",
            nativeQuery = true)
    List<KeyCountRow> countUsersByStatus();

    @Query(
            value =
                    """
                    SELECT r.code AS key, count(DISTINCT ur.user_id) AS count
                    FROM user_roles ur
                    JOIN roles r ON r.id = ur.role_id
                    GROUP BY r.code
                    ORDER BY count DESC
                    """,
            nativeQuery = true)
    List<KeyCountRow> countUsersByRole();

    @Query(
            value =
                    """
                    SELECT to_char(created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD') AS key,
                           count(*) AS count
                    FROM users
                    WHERE created_at >= :since
                    GROUP BY 1
                    ORDER BY 1
                    """,
            nativeQuery = true)
    List<KeyCountRow> countDailyRegistrations(@Param("since") Instant since);

    record PendingUser(UUID id, String email, String status, Instant createdAt) {}

    record Registration(
            UUID id,
            UUID userId,
            UUID challengeId,
            String firstName,
            String lastName,
            String passwordHash,
            Instant requestExpiresAt,
            Instant otpExpiresAt,
            String otpHmac,
            boolean closed) {
        @Override
        public String toString() {
            return "Registration[redacted]";
        }
    }

    record Account(
            UUID id,
            String email,
            String status,
            int authVersion,
            String passwordHash,
            boolean verified,
            Instant lockedUntil) {
        public Account(
                UUID id,
                String email,
                String status,
                int authVersion,
                String passwordHash,
                boolean verified) {
            this(id, email, status, authVersion, passwordHash, verified, null);
        }

        public boolean eligible(Instant now) {
            if (!verified) {
                return false;
            }
            if ("ACTIVE".equals(status)) {
                return true;
            }
            return "LOCKED".equals(status) && lockedUntil != null && !lockedUntil.isAfter(now);
        }

        public boolean eligible() {
            return eligible(Instant.now());
        }

        @Override
        public String toString() {
            return "ResetAccount[redacted]";
        }
    }

    record Challenge(UUID id, String hmac, Instant expiresAt, boolean closed) {
        @Override
        public String toString() {
            return "ResetChallenge[redacted]";
        }
    }

    record Grant(UUID id, int authVersion, Instant expiresAt, boolean closed) {}
}
