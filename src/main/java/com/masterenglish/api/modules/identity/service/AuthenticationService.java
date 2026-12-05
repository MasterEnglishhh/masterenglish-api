package com.masterenglish.api.modules.identity.service;

import com.masterenglish.api.modules.identity.dto.response.LoginResult;
import com.masterenglish.api.modules.identity.dto.response.RefreshResult;
import java.util.UUID;

public interface AuthenticationService {

    LoginResult authenticate(String email, String password, String userAgent, String clientIp);

    RefreshResult refresh(String rawRefreshToken);

    default RefreshResult refresh(String rawRefreshToken, String clientIp) {
        return refresh(rawRefreshToken);
    }

    void logout(UUID sessionId);

    void logout(String accessToken, String rawRefreshToken);
}
