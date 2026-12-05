package com.masterenglish.api.modules.identity.repository;

import com.masterenglish.api.modules.identity.entity.AuthSession;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface AuthSessionRepository extends JpaRepository<AuthSession, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM AuthSession s WHERE s.id = :id")
    Optional<AuthSession> findByIdForUpdate(@Param("id") UUID id);

    @Query(
            "SELECT count(s) FROM AuthSession s WHERE s.user.id = :userId AND s.revokedAt IS NULL AND s.expiresAt > :now")
    long countActiveSessions(@Param("userId") UUID userId, @Param("now") Instant now);

    @Query(
            "SELECT s FROM AuthSession s WHERE s.user.id = :userId AND s.revokedAt IS NULL AND s.expiresAt > :now ORDER BY s.createdAt ASC")
    List<AuthSession> findActiveSessionsOldestFirst(
            @Param("userId") UUID userId, @Param("now") Instant now);

    @Query(
            "SELECT s FROM AuthSession s JOIN FETCH s.user u LEFT JOIN FETCH u.userRoles ur LEFT JOIN FETCH ur.role WHERE s.id = :id AND s.revokedAt IS NULL AND s.expiresAt > :now")
    Optional<AuthSession> findActiveSessionWithUser(
            @Param("id") UUID id, @Param("now") Instant now);

    List<AuthSession> findByUserId(UUID userId);

    @Query(
            "SELECT s.user.id, count(s) FROM AuthSession s WHERE s.user.id IN :userIds AND s.revokedAt IS NULL AND s.expiresAt > :now GROUP BY s.user.id")
    List<Object[]> countActiveSessionsForUsers(
            @Param("userIds") java.util.Collection<UUID> userIds, @Param("now") Instant now);

    /**
     * shortcut: phiên cũ bị dọn thì mất mốc đăng nhập, thêm cột users.last_login_at nếu cần giữ
     * lâu.
     */
    @Query(
            "SELECT s.user.id, max(s.createdAt) FROM AuthSession s WHERE s.user.id IN :userIds GROUP BY s.user.id")
    List<Object[]> findLastLoginForUsers(@Param("userIds") java.util.Collection<UUID> userIds);

    @org.springframework.data.jpa.repository.Modifying
    @Query(
            "UPDATE AuthSession s SET s.revokedAt = :now, s.revokeReason = :reason WHERE s.user.id = :userId AND s.revokedAt IS NULL")
    int revokeAllActiveSessions(
            @Param("userId") UUID userId,
            @Param("reason") com.masterenglish.api.modules.identity.entity.RevokeReason reason,
            @Param("now") Instant now);

    @org.springframework.data.jpa.repository.Modifying
    @Query(
            value =
                    """
                    DELETE FROM auth_sessions
                    WHERE id IN (
                        SELECT id FROM auth_sessions
                        WHERE expires_at < :cutoff
                           OR (revoked_at IS NOT NULL AND revoked_at < :cutoff)
                        ORDER BY expires_at ASC
                        LIMIT :batchSize
                    )
                    """,
            nativeQuery = true)
    int deleteExpiredSessions(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);
}
