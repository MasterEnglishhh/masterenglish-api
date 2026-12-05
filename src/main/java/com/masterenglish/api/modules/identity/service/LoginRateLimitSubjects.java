package com.masterenglish.api.modules.identity.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class LoginRateLimitSubjects {
    public static final String EMAIL_SCOPE = "LOGIN_FAILURE_EMAIL";
    public static final String IP_SCOPE = "LOGIN_IP";
    public static final String REFRESH_IP_SCOPE = "AUTH_REFRESH_IP";
    public static final String PASSWORD_RESET_IP_SCOPE = "PASSWORD_RESET_IP";
    public static final int EMAIL_LIMIT = 5;
    public static final int IP_LIMIT = 300;
    public static final int REFRESH_IP_LIMIT = 60;
    public static final int PASSWORD_RESET_IP_LIMIT = 15;
    public static final int WINDOW_SECONDS = 900;
    public static final int BLOCK_SECONDS = 900;

    private final SecretKeySpec key;

    LoginRateLimitSubjects(@Value("${app.security.rate-limit.secret:}") String rateLimitSecret) {
        if (rateLimitSecret == null
                || rateLimitSecret.isBlank()
                || rateLimitSecret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException(
                    "RATE_LIMIT_SECRET must be configured with at least 32 bytes.");
        }
        this.key =
                new SecretKeySpec(rateLimitSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String emailHash(String email) {
        return email == null || email.isBlank()
                ? null
                : hash(email.trim().toLowerCase(Locale.ROOT));
    }

    public String ipHash(String ip) {
        return ip == null || ip.isBlank() ? null : hash(ip.trim());
    }

    private String hash(String value) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Failed to compute rate-limit HMAC.", exception);
        }
    }
}
