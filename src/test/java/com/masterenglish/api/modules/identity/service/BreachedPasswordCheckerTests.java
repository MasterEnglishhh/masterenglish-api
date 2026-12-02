package com.masterenglish.api.modules.identity.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.masterenglish.api.common.error.BusinessException;
import com.masterenglish.api.common.error.ErrorCode;
import com.masterenglish.api.config.RegistrationProperties;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class BreachedPasswordCheckerTests {

    @SuppressWarnings("unchecked")
    @Test
    void failOpenAndCircuitBreakerSkipRepeatedUpstreamCallsAndRecoverAfterCooldown()
            throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-11-28T00:00:00Z"));
        Clock clock =
                new Clock() {
                    @Override
                    public ZoneId getZone() {
                        return ZoneOffset.UTC;
                    }

                    @Override
                    public Clock withZone(ZoneId zone) {
                        return this;
                    }

                    @Override
                    public Instant instant() {
                        return now.get();
                    }
                };
        HttpClient httpClient = mock(HttpClient.class);
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("upstream timeout"));

        RegistrationProperties failOpenProps =
                new RegistrationProperties(
                        "0123456789abcdef0123456789abcdef", false, "", true, true);
        BreachedPasswordChecker checker =
                new BreachedPasswordChecker(failOpenProps, clock, httpClient);

        // First call fails over to fail-open and opens 30s circuit.
        assertThatCode(() -> checker.rejectIfBreached("VeryStrong#Pass123"))
                .doesNotThrowAnyException();
        // Subsequent calls during 30s cooldown skip upstream HTTP altogether.
        now.set(now.get().plusSeconds(10));
        assertThatCode(() -> checker.rejectIfBreached("AnotherStrong#Pass456"))
                .doesNotThrowAnyException();
        verify(httpClient, times(1)).send(any(HttpRequest.class), any());

        // Advance past 30s cooldown: recovers and enforces PASSWORD_REJECTED for breached hash.
        now.set(now.get().plusSeconds(25));
        String candidate = "RecoverBreached#999";
        String sha1 =
                HexFormat.of()
                        .withUpperCase()
                        .formatHex(
                                MessageDigest.getInstance("SHA-1")
                                        .digest(candidate.getBytes(StandardCharsets.UTF_8)));
        String body = sha1.substring(5) + ":42\r\n";
        HttpResponse<InputStream> okResponse = mock(HttpResponse.class);
        when(okResponse.statusCode()).thenReturn(200);
        when(okResponse.body())
                .thenReturn(new ByteArrayInputStream(body.getBytes(StandardCharsets.US_ASCII)));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(okResponse);

        assertThatThrownBy(() -> checker.rejectIfBreached(candidate))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex -> assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.PASSWORD_REJECTED));
        verify(httpClient, times(2)).send(any(HttpRequest.class), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void failClosedThrowsServiceUnavailableOnHttpError() throws Exception {
        HttpClient httpClient = mock(HttpClient.class);
        HttpResponse<InputStream> badResponse = mock(HttpResponse.class);
        when(badResponse.statusCode()).thenReturn(503);
        when(badResponse.body()).thenReturn(InputStream.nullInputStream());
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(badResponse);

        RegistrationProperties failClosedProps =
                new RegistrationProperties(
                        "0123456789abcdef0123456789abcdef", false, "", true, false);
        BreachedPasswordChecker checker =
                new BreachedPasswordChecker(
                        failClosedProps,
                        Clock.fixed(Instant.parse("2026-11-28T00:00:00Z"), ZoneOffset.UTC),
                        httpClient);

        assertThatThrownBy(() -> checker.rejectIfBreached("SomeStrong#Pass123"))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        ex ->
                                assertThat(ex.getErrorCode())
                                        .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }
}
