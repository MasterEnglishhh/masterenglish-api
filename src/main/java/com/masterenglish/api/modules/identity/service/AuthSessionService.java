package com.masterenglish.api.modules.identity.service;

import com.masterenglish.api.modules.identity.dto.response.LoginResult;
import com.masterenglish.api.modules.identity.dto.response.RefreshResult;
import com.masterenglish.api.modules.identity.dto.response.UserSessionResponse;
import com.masterenglish.api.modules.identity.entity.RevokeReason;
import com.masterenglish.api.modules.identity.entity.User;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AuthSessionService {

    LoginResult createSession(User user, String userAgent, String clientIp);

    RefreshResult rotateRefreshToken(String rawRefreshToken);

    void revokeSession(UUID sessionId, RevokeReason reason);

    boolean isSessionActive(UUID sessionId, int userAuthVersion);

    Optional<User> findActiveSessionUser(UUID sessionId, int userAuthVersion);

    List<UserSessionResponse> listActiveSessions(UUID userId, UUID currentSessionId);

    void revokeAllSessionsForLogout(UUID userId, UUID exceptSessionId);

    void revokeAllSessions(UUID userId, UUID exceptSessionId, RevokeReason reason);
}
