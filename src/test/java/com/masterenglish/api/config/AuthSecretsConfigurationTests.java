package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.masterenglish.api.modules.identity.service.LoginRateLimitSubjects;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class AuthSecretsConfigurationTests {
    @Test
    void jwtHasNoProductionDefaultKey() {
        assertThatThrownBy(() -> new JwtProperties(null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JWT_SECRET");
        assertThatThrownBy(() -> new JwtProperties("too-short", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        String key = "a".repeat(64);
        assertThat(new JwtProperties(key, "issuer", Duration.ofMinutes(15)).toString())
                .doesNotContain(key);
    }

    @Test
    void otpRequiresAnIndependentSecretAndValidSender() {
        assertThatThrownBy(() -> new RegistrationProperties("", false, "", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("OTP_HMAC_SECRET");
        assertThatThrownBy(() -> new RegistrationProperties("b".repeat(64), true, "", false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MAIL_FROM");
    }

    @Test
    void rateLimitSecretRequiresAtLeast32Bytes() {
        assertThatThrownBy(() -> LoginRateLimitSubjectsTestHelper.create(""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RATE_LIMIT_SECRET");
        assertThatThrownBy(() -> LoginRateLimitSubjectsTestHelper.create("short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("RATE_LIMIT_SECRET");
    }

    private static final class LoginRateLimitSubjectsTestHelper {
        private static void create(String secret) {
            try {
                var ctor = LoginRateLimitSubjects.class.getDeclaredConstructor(String.class);
                ctor.setAccessible(true);
                ctor.newInstance(secret);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                if (ex.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new RuntimeException(ex.getCause());
            } catch (ReflectiveOperationException ex) {
                throw new RuntimeException(ex);
            }
        }
    }
}
