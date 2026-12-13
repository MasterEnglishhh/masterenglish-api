package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class ProductionReadinessValidatorTests {

    private static final String SECRET = "test-only-otp-hmac-secret-at-least-32-bytes-long";

    private static RegistrationProperties registration(boolean mail) {
        return new RegistrationProperties(SECRET, mail, "no-reply@example.com", true);
    }

    @Test
    void validate_safeSettings_returnsNoProblems() {
        var web = new WebSecurityProperties(List.of("https://app.example.com"), true);

        assertThat(
                        ProductionReadinessValidator.validate(
                                web, registration(true), "health", "false", "smtp.example.com"))
                .isEmpty();
    }

    @Test
    void validate_missingSmtpHostOrFromWhenMailEnabled_isRejected() {
        var web = new WebSecurityProperties(List.of("https://app.example.com"), true);
        assertThat(
                        ProductionReadinessValidator.validate(
                                web, registration(true), "health", "false", " "))
                .containsExactly("SMTP_HOST must be set when MAIL_ENABLED=true");
        assertThatThrownBy(() -> new RegistrationProperties(SECRET, true, " ", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("MAIL_FROM");
    }

    @Test
    void validate_unsafeSettings_reportsEveryProblem() {
        var web = new WebSecurityProperties(List.of("http://app.example.com"), false);

        assertThat(
                        ProductionReadinessValidator.validate(
                                web, registration(false), "health,env", "true"))
                .hasSize(5);
    }

    @Test
    void validate_noOrigins_isRejected() {
        var web = new WebSecurityProperties(List.of(), true);

        assertThat(
                        ProductionReadinessValidator.validate(
                                web, registration(true), "health", "false"))
                .hasSize(1);
    }
}
