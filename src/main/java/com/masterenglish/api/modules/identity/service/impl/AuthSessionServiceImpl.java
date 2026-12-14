package com.masterenglish.api.modules.identity.service.impl;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.infrastructure.security.JwtTokenService;
import com.masterenglish.api.modules.identity.dto.response.LoginResult;
import com.masterenglish.api.modules.identity.dto.response.RefreshResult;
import com.masterenglish.api.modules.identity.dto.response.UserSessionResponse;
import com.masterenglish.api.modules.identity.entity.AuthSession;
import com.masterenglish.api.modules.identity.entity.RefreshToken;
import com.masterenglish.api.modules.identity.entity.RevokeReason;
import com.masterenglish.api.modules.identity.entity.User;
import com.masterenglish.api.modules.identity.repository.AuthSessionRepository;
import com.masterenglish.api.modules.identity.repository.RefreshTokenRepository;
import com.masterenglish.api.modules.identity.repository.UserRepository;
import com.masterenglish.api.modules.identity.service.AuthSessionService;
import com.masterenglish.api.modules.identity.service.RefreshGracePeriodException;
import com.masterenglish.api.modules.identity.service.UserProfileMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class AuthSessionServiceImpl implements AuthSessionService {

    public static final int MAX_ACTIVE_SESSIONS = 5;
    public static final Duration SESSION_DURATION = Duration.ofDays(7);
    public static final Duration ACCESS_TOKEN_DURATION = Duration.ofMinutes(15);
    public static final Duration ROTATION_GRACE_PERIOD = Duration.ofSeconds(15);

    private final AuthSessionRepository authSessionRepository;
    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository users;
    private final JwtTokenService jwtTokenService;
    private final Clock clock;

    @Autowired
    public AuthSessionServiceImpl(
            AuthSessionRepository authSessionRepository,
            RefreshTokenRepository refreshTokenRepository,
            UserRepository users,
            JwtTokenService jwtTokenService,
            Clock clock) {
        this.authSessionRepository = Objects.requireNonNull(authSessionRepository);
        this.refreshTokenRepository = Objects.requireNonNull(refreshTokenRepository);
        this.users = Objects.requireNonNull(users);
        this.jwtTokenService = Objects.requireNonNull(jwtTokenService);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    @Transactional
    public LoginResult createSession(User authenticatedUser, String userAgent, String clientIp) {
        Objects.requireNonNull(authenticatedUser, "user must not be null");
        // Credential verification occurs before this transaction; serialize issuance with
        // revocation.
        User user =
                users.findByIdForUpdate(authenticatedUser.getId())
                        .filter(
                                current ->
                                        current.getAuthVersion()
                                                == authenticatedUser.getAuthVersion())
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.UNAUTHENTICATED,
                                                "Email hoặc mật khẩu không chính xác"));
        Instant now = clock.instant();
        if (user.getEmailVerifiedAt() == null || (!user.isActive() && !user.isLockExpired(now))) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Email hoặc mật khẩu không chính xác");
        }
        if (user.isLockExpired(now)) {
            user.unlock();
            user = users.saveAndFlush(user);
        }

        long activeCount = authSessionRepository.countActiveSessions(user.getId(), now);
        if (activeCount >= MAX_ACTIVE_SESSIONS) {
            List<AuthSession> oldestSessions =
                    authSessionRepository.findActiveSessionsOldestFirst(user.getId(), now);
            int toRevoke = (int) (activeCount - MAX_ACTIVE_SESSIONS + 1);
            for (int i = 0; i < Math.min(toRevoke, oldestSessions.size()); i++) {
                AuthSession oldest = oldestSessions.get(i);
                oldest.revoke(RevokeReason.SESSION_LIMIT, now);
                authSessionRepository.save(oldest);
                refreshTokenRepository
                        .findBySessionIdAndRevokedAtIsNull(oldest.getId())
                        .ifPresent(
                                token -> {
                                    token.revoke(now);
                                    refreshTokenRepository.save(token);
                                });
            }
        }

        Instant sessionExpiresAt = now.plus(SESSION_DURATION);
        AuthSession session = new AuthSession(user, clientIp, userAgent, sessionExpiresAt, now);
        session = authSessionRepository.saveAndFlush(session);

        String rawRefreshToken = jwtTokenService.generateRawRefreshToken();
        String tokenHash = jwtTokenService.hashToken(rawRefreshToken);
        RefreshToken refreshToken =
                new RefreshToken(session, tokenHash, session.getExpiresAt(), now);
        refreshTokenRepository.saveAndFlush(refreshToken);

        Duration accessTokenDuration = jwtTokenService.effectiveAccessTokenDuration();
        String accessToken =
                jwtTokenService.generateAccessToken(
                        user.getId(),
                        session.getId(),
                        user.getAuthVersion(),
                        user.getRoleNames(),
                        accessTokenDuration);

        Duration refreshTokenDuration = Duration.between(now, session.getExpiresAt());
        return new LoginResult(
                UserProfileMapper.from(user),
                accessToken,
                rawRefreshToken,
                accessTokenDuration,
                refreshTokenDuration);
    }

    @Override
    @Transactional(noRollbackFor = BusinessException.class)
    public RefreshResult rotateRefreshToken(String rawRefreshToken) {
        log.debug("Rotating authentication session token");
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        Instant now = clock.instant();
        String tokenHash = jwtTokenService.hashToken(rawRefreshToken);

        RefreshToken oldToken =
                refreshTokenRepository
                        .findByTokenHashWithSessionAndUser(tokenHash)
                        .orElseThrow(
                                () ->
                                        new BusinessException(
                                                ErrorCode.UNAUTHENTICATED,
                                                "Phiên làm việc không hợp lệ hoặc đã hết hạn."));

        AuthSession session = oldToken.getSession();
        if (session == null) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        session = authSessionRepository.findByIdForUpdate(session.getId()).orElse(session);

        if (oldToken.getRevokedAt() != null) {
            boolean withinGracePeriod =
                    session.getRevokedAt() == null
                            && oldToken.getReplacedById() != null
                            && Duration.between(oldToken.getRevokedAt(), now)
                                            .compareTo(ROTATION_GRACE_PERIOD)
                                    <= 0;
            if (withinGracePeriod) {
                throw new RefreshGracePeriodException();
            }
            if (session.getRevokedAt() == null) {
                session.revoke(RevokeReason.SECURITY, now);
                authSessionRepository.saveAndFlush(session);
            }
            refreshTokenRepository
                    .findBySessionIdAndRevokedAtIsNull(session.getId())
                    .ifPresent(
                            activeToken -> {
                                activeToken.revoke(now);
                                refreshTokenRepository.saveAndFlush(activeToken);
                            });
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        if (session.getRevokedAt() != null) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        if (!oldToken.getExpiresAt().isAfter(now) || !session.getExpiresAt().isAfter(now)) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        User user = session.getUser();
        if (user == null
                || user.getEmailVerifiedAt() == null
                || (!user.isActive() && !user.isLockExpired(now))) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }
        if (user.isLockExpired(now)) {
            user = users.findByIdForUpdate(user.getId()).orElse(user);
            if (user.isLockExpired(now)) {
                user.unlock();
                user = users.saveAndFlush(user);
            }
        }

        String newRawRefreshToken = jwtTokenService.generateRawRefreshToken();
        String newTokenHash = jwtTokenService.hashToken(newRawRefreshToken);

        RefreshToken newToken =
                new RefreshToken(session, newTokenHash, session.getExpiresAt(), now);

        oldToken.revoke(newToken.getId(), now);
        oldToken.markUsed(now);
        refreshTokenRepository.saveAndFlush(oldToken);

        newToken = refreshTokenRepository.saveAndFlush(newToken);

        session.touch(now);
        authSessionRepository.save(session);

        Duration remainingSessionDuration = Duration.between(now, session.getExpiresAt());
        if (remainingSessionDuration.isNegative() || remainingSessionDuration.isZero()) {
            throw new BusinessException(
                    ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
        }

        Duration configuredAccessDuration = jwtTokenService.effectiveAccessTokenDuration();
        Duration accessTokenDuration =
                remainingSessionDuration.compareTo(configuredAccessDuration) < 0
                        ? remainingSessionDuration
                        : configuredAccessDuration;

        String accessToken =
                jwtTokenService.generateAccessToken(
                        user.getId(),
                        session.getId(),
                        user.getAuthVersion(),
                        user.getRoleNames(),
                        accessTokenDuration);

        return new RefreshResult(
                accessToken, newRawRefreshToken, accessTokenDuration, remainingSessionDuration);
    }

    @Override
    @Transactional
    public void revokeSession(UUID sessionId, RevokeReason reason) {
        if (sessionId == null) {
            return;
        }
        Instant now = clock.instant();
        authSessionRepository
                .findById(sessionId)
                .ifPresent(
                        session -> {
                            if (session.getRevokedAt() == null) {
                                session.revoke(reason != null ? reason : RevokeReason.LOGOUT, now);
                                authSessionRepository.save(session);
                            }
                            refreshTokenRepository
                                    .findBySessionIdAndRevokedAtIsNull(sessionId)
                                    .ifPresent(
                                            token -> {
                                                token.revoke(now);
                                                refreshTokenRepository.save(token);
                                            });
                        });
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isSessionActive(UUID sessionId, int userAuthVersion) {
        return findActiveSessionUser(sessionId, userAuthVersion).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<User> findActiveSessionUser(UUID sessionId, int userAuthVersion) {
        if (sessionId == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return authSessionRepository
                .findActiveSessionWithUser(sessionId, now)
                .map(AuthSession::getUser)
                .filter(
                        user ->
                                user.getEmailVerifiedAt() != null
                                        && (user.isActive() || user.isLockExpired(now))
                                        && user.getAuthVersion() == userAuthVersion);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UserSessionResponse> listActiveSessions(UUID userId, UUID currentSessionId) {
        Objects.requireNonNull(userId, "userId must not be null");
        Instant now = clock.instant();
        Comparator<AuthSession> byCurrentThenRecent =
                Comparator.comparing(
                                (AuthSession session) ->
                                        Objects.equals(session.getId(), currentSessionId))
                        .reversed()
                        .thenComparing(
                                AuthSessionServiceImpl::effectiveLastActiveAt,
                                Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(
                                AuthSession::getCreatedAt,
                                Comparator.nullsLast(Comparator.reverseOrder()));
        return authSessionRepository.findActiveSessionsOldestFirst(userId, now).stream()
                .sorted(byCurrentThenRecent)
                .map(
                        session ->
                                new UserSessionResponse(
                                        session.getId(),
                                        session.getIpAddress(),
                                        session.getUserAgent(),
                                        session.getCreatedAt(),
                                        effectiveLastActiveAt(session),
                                        session.getExpiresAt(),
                                        Objects.equals(session.getId(), currentSessionId)))
                .toList();
    }

    private static Instant effectiveLastActiveAt(AuthSession session) {
        return session.getLastActiveAt() != null
                ? session.getLastActiveAt()
                : session.getCreatedAt();
    }

    @Override
    @Transactional
    public void revokeAllSessionsForLogout(UUID userId, UUID exceptSessionId) {
        revokeAllSessions(userId, exceptSessionId, RevokeReason.LOGOUT);
    }

    @Override
    @Transactional
    public void revokeAllSessions(UUID userId, UUID exceptSessionId, RevokeReason reason) {
        Objects.requireNonNull(userId, "userId must not be null");
        Instant now = clock.instant();
        RevokeReason effectiveReason = reason != null ? reason : RevokeReason.LOGOUT;
        if (exceptSessionId == null) {
            authSessionRepository.revokeAllActiveSessions(userId, effectiveReason, now);
            refreshTokenRepository.revokeAllActiveTokensForUser(userId, now);
            return;
        }
        List<AuthSession> active = authSessionRepository.findActiveSessionsOldestFirst(userId, now);
        for (AuthSession session : active) {
            if (!Objects.equals(session.getId(), exceptSessionId)) {
                session.revoke(effectiveReason, now);
                authSessionRepository.save(session);
                refreshTokenRepository
                        .findBySessionIdAndRevokedAtIsNull(session.getId())
                        .ifPresent(
                                token -> {
                                    token.revoke(now);
                                    refreshTokenRepository.save(token);
                                });
            }
        }
    }
}
