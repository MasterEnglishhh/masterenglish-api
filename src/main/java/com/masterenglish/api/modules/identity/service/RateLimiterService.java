package com.masterenglish.api.modules.identity.service;

public interface RateLimiterService {

    void checkLoginRateLimit(String email, String clientIp);

    void recordLoginFailure(String email, String clientIp);

    void resetLoginFailure(String email);

    default void checkAndRecordIpRateLimit(
            String scope, String clientIp, int limit, String message) {}

    default void checkIpRateLimit(String scope, String clientIp, String message) {}

    default void recordIpRateLimitFailure(String scope, String clientIp, int limit) {}
}
