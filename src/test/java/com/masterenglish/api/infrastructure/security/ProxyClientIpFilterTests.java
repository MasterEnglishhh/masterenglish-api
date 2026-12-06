package com.masterenglish.api.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ProxyClientIpFilterTests {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    @Test
    void rejectsSecretShorterThan32Bytes() {
        assertThatThrownBy(() -> new ProxyClientIpFilter("too-short"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("32 bytes");
    }

    @Test
    void restoresIpv4AndIpv6WhenSignatureIsValid() throws Exception {
        ProxyClientIpFilter filter = new ProxyClientIpFilter(SECRET);

        for (String[] pair :
                new String[][] {
                    {"203.0.113.42", "203.0.113.42"},
                    {"2001:db8::1", "2001:db8:0:0:0:0:0:1"},
                }) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setRemoteAddr("172.18.0.5");
            request.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP, pair[0]);
            request.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP_SIG, sign(SECRET, pair[0]));
            AtomicReference<String> seen = new AtomicReference<>();

            filter.doFilter(
                    request,
                    new MockHttpServletResponse(),
                    (req, res) -> seen.set(req.getRemoteAddr()));

            assertThat(seen.get()).isEqualTo(pair[1]);
        }
    }

    @Test
    void ignoresSpoofedOrInvalidHeadersAndFallsBackToRemoteAddr() throws Exception {
        ProxyClientIpFilter filter = new ProxyClientIpFilter(SECRET);

        MockHttpServletRequest badSig = new MockHttpServletRequest();
        badSig.setRemoteAddr("172.18.0.5");
        badSig.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP, "203.0.113.42");
        badSig.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP_SIG, "0".repeat(64));

        MockHttpServletRequest missingSig = new MockHttpServletRequest();
        missingSig.setRemoteAddr("172.18.0.5");
        missingSig.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP, "203.0.113.42");

        MockHttpServletRequest invalidIp = new MockHttpServletRequest();
        invalidIp.setRemoteAddr("172.18.0.5");
        invalidIp.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP, "not-an-ip");
        invalidIp.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP_SIG, sign(SECRET, "not-an-ip"));

        for (MockHttpServletRequest request :
                new MockHttpServletRequest[] {badSig, missingSig, invalidIp}) {
            AtomicReference<String> seen = new AtomicReference<>();
            filter.doFilter(
                    request,
                    new MockHttpServletResponse(),
                    (req, res) -> seen.set(req.getRemoteAddr()));
            assertThat(seen.get()).isEqualTo("172.18.0.5");
        }
    }

    @Test
    void noOpWhenSecretIsBlank() throws Exception {
        ProxyClientIpFilter filter = new ProxyClientIpFilter("");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.2");
        request.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP, "203.0.113.42");
        request.addHeader(ProxyClientIpFilter.HEADER_CLIENT_IP_SIG, sign(SECRET, "203.0.113.42"));
        AtomicReference<String> seen = new AtomicReference<>();

        filter.doFilter(
                request,
                new MockHttpServletResponse(),
                (req, res) -> seen.set(req.getRemoteAddr()));

        assertThat(seen.get()).isEqualTo("10.0.0.2");
    }

    private static String sign(String secret, String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }
}
