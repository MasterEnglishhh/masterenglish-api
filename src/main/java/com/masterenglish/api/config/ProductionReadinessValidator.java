package com.masterenglish.api.config;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fails startup on staging/production when a security-relevant setting is unsafe. Local and test
 * runs keep their relaxed defaults because this bean is limited to the {@code staging} and {@code
 * production} profiles.
 */
@Slf4j
@Component
@Profile({"staging", "production"})
class ProductionReadinessValidator implements InitializingBean {

    private final WebSecurityProperties web;
    private final RegistrationProperties registration;
    private final Environment environment;

    ProductionReadinessValidator(
            WebSecurityProperties web,
            RegistrationProperties registration,
            Environment environment) {
        this.web = web;
        this.registration = registration;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        List<String> problems =
                validate(
                        web,
                        registration,
                        environment.getProperty("management.endpoints.web.exposure.include", ""),
                        environment.getProperty("springdoc.api-docs.enabled", "false"),
                        environment.getProperty("spring.mail.host", ""));
        if (!problems.isEmpty()) {
            throw new IllegalStateException(
                    "Unsafe production configuration: " + String.join("; ", problems));
        }
        if (registration.isBreachCheckFailOpen()) {
            log.warn(
                    "PASSWORD_BREACH_CHECK_FAIL_OPEN=true: registration continues when the breach"
                            + " service is unavailable.");
        }
        if (environment.getProperty("notification.mail.web-base-url", "").isBlank()) {
            log.warn(
                    "NOTIFICATION_WEB_BASE_URL is blank: reminder and content emails will not be"
                            + " delivered.");
        }
        if (!Boolean.parseBoolean(environment.getProperty("app.storage.r2.enabled", "false"))) {
            log.warn(
                    "R2_ENABLED=false: media uploads, imports, and vocabulary pronunciations will"
                            + " return 503.");
        }
    }

    static List<String> validate(
            WebSecurityProperties web,
            RegistrationProperties registration,
            String actuatorExposure,
            String apiDocsEnabled) {
        return validate(web, registration, actuatorExposure, apiDocsEnabled, "smtp.example.com");
    }

    static List<String> validate(
            WebSecurityProperties web,
            RegistrationProperties registration,
            String actuatorExposure,
            String apiDocsEnabled,
            String smtpHost) {
        var problems = new ArrayList<String>();
        if (web.allowedOrigins().isEmpty()) {
            problems.add("APP_SECURITY_ALLOWED_ORIGINS must list the browser origin");
        }
        for (String origin : web.allowedOrigins()) {
            if (!"https".equals(URI.create(origin).getScheme())) {
                problems.add("allowed origin must use https: " + origin);
            }
        }
        if (!web.cookieSecure()) {
            problems.add("APP_SECURITY_COOKIE_SECURE must be true");
        }
        if (!registration.mailEnabled()) {
            problems.add("MAIL_ENABLED must be true so OTP emails are delivered");
        } else {
            if (smtpHost == null || smtpHost.isBlank()) {
                problems.add("SMTP_HOST must be set when MAIL_ENABLED=true");
            }
            if (registration.from() == null || registration.from().isBlank()) {
                problems.add("MAIL_FROM must be set when MAIL_ENABLED=true");
            }
        }
        for (String endpoint : actuatorExposure.split(",")) {
            String name = endpoint.trim();
            if (!name.isEmpty() && !"health".equals(name)) {
                problems.add("actuator exposes '" + name + "'; only 'health' is allowed");
            }
        }
        if (Boolean.parseBoolean(apiDocsEnabled)) {
            problems.add("springdoc must stay disabled");
        }
        return problems;
    }
}
