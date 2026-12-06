package com.masterenglish.api.modules.identity.service;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;

/**
 * Thrown when a rotated refresh token is replayed inside {@code ROTATION_GRACE_PERIOD}. The session
 * remains active in storage and callers must not wipe the client's auth cookies.
 */
public class RefreshGracePeriodException extends BusinessException {

    public RefreshGracePeriodException() {
        super(ErrorCode.UNAUTHENTICATED, "Phiên làm việc không hợp lệ hoặc đã hết hạn.");
    }
}
