package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;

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
        var blankFrom = new RegistrationProperties(SECRET, true, " ", true);

        assertThat(
                        ProductionReadinessValidator.validate(
                                web, blankFrom, "health", "false", " "))
                .hasSize(2);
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
