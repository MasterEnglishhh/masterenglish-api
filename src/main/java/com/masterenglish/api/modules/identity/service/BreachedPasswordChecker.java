package com.masterenglish.api.modules.identity.service;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.config.RegistrationProperties;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Only a five-character hash prefix leaves this server; never a password or full hash. */
@Slf4j
@Service
public class BreachedPasswordChecker {

    private static final Duration CIRCUIT_COOLDOWN = Duration.ofSeconds(30);

    private final RegistrationProperties properties;
    private final Clock clock;
    private final HttpClient client;
    private final AtomicReference<Instant> circuitOpenUntil = new AtomicReference<>();

    public BreachedPasswordChecker(RegistrationProperties properties) {
        this(properties, Clock.systemUTC());
    }

    @Autowired
    public BreachedPasswordChecker(RegistrationProperties properties, Clock clock) {
        this(
                properties,
                clock,
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build());
    }

    BreachedPasswordChecker(RegistrationProperties properties, Clock clock, HttpClient client) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.client = Objects.requireNonNull(client, "client must not be null");
    }

    public void rejectIfBreached(String password) {
        if (!properties.breachCheckEnabled()) return;
        Instant now = clock.instant();
        Instant openUntil = circuitOpenUntil.get();
        if (openUntil != null && openUntil.isAfter(now)) {
            if (properties.isBreachCheckFailOpen()) {
                log.warn(
                        "Password breach check bypassed while circuit is open until {}", openUntil);
                return;
            }
            throw unavailable();
        }
        String hash;
        try {
            hash =
                    HexFormat.of()
                            .withUpperCase()
                            .formatHex(
                                    MessageDigest.getInstance("SHA-1")
                                            .digest(password.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        HttpRequest request =
                HttpRequest.newBuilder(
                                URI.create(
                                        "https://api.pwnedpasswords.com/range/"
                                                + hash.substring(0, 5)))
                        .timeout(Duration.ofSeconds(3))
                        .header("Add-Padding", "true")
                        .header("User-Agent", "MasterEnglish-Password-Check")
                        .GET()
                        .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) {
                    handleUnavailable(now, "status=" + response.statusCode());
                    return;
                }
                byte[] bytes = body.readNBytes(200001);
                if (bytes.length > 200000) {
                    handleUnavailable(now, "response-too-large");
                    return;
                }
                circuitOpenUntil.set(null);
                if (matchesRange(hash.substring(5), new String(bytes, StandardCharsets.US_ASCII))) {
                    throw new BusinessException(
                            ErrorCode.PASSWORD_REJECTED,
                            "Mật khẩu này đã xuất hiện trong dữ liệu bị lộ. Vui lòng chọn mật khẩu khác.");
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            handleUnavailable(now, "interrupted");
        } catch (IOException e) {
            handleUnavailable(now, e.getClass().getSimpleName());
        }
    }

    private void handleUnavailable(Instant now, String reason) {
        circuitOpenUntil.set(now.plus(CIRCUIT_COOLDOWN));
        if (properties.isBreachCheckFailOpen()) {
            log.warn(
                    "Password breach check unavailable ({}); failing open for {}s",
                    reason,
                    CIRCUIT_COOLDOWN.toSeconds());
            return;
        }
        throw unavailable();
    }

    static boolean matchesRange(String suffix, String response) {
        for (String line : response.split("\\R")) {
            String[] parts = line.strip().split(":", 2);
            if (parts.length == 2
                    && parts[0].equalsIgnoreCase(suffix)
                    && parts[1].matches("[1-9][0-9]*")) return true;
        }
        return false;
    }

    private static BusinessException unavailable() {
        log.warn("Password breach check unavailable");
        return new BusinessException(
                ErrorCode.SERVICE_UNAVAILABLE,
                "Chưa thể kiểm tra độ an toàn của mật khẩu. Vui lòng thử lại sau.");
    }
}
