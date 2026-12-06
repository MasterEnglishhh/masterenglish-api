package com.masterenglish.api.infrastructure.security;

import com.masterenglish.api.common.security.IpAddressNormalizer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Restores the real client IP forwarded by the Cloudflare Pages Function proxy when signed with
 * {@code PROXY_CLIENT_IP_SECRET}. Unsigned or invalid headers fall back silently to {@link
 * HttpServletRequest#getRemoteAddr()}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ProxyClientIpFilter extends OncePerRequestFilter {

    public static final String HEADER_CLIENT_IP = "X-Proxy-Client-Ip";
    public static final String HEADER_CLIENT_IP_SIG = "X-Proxy-Client-Ip-Sig";

    private final SecretKeySpec key;

    public ProxyClientIpFilter(
            @Value("${app.security.proxy-client-ip-secret:}") String secret) {
        if (secret == null || secret.isBlank()) {
            this.key = null;
        } else {
            byte[] secretBytes = secret.strip().getBytes(StandardCharsets.UTF_8);
            if (secretBytes.length < 32) {
                throw new IllegalArgumentException(
                        "PROXY_CLIENT_IP_SECRET must be at least 32 bytes when configured.");
            }
            this.key = new SecretKeySpec(secretBytes, "HmacSHA256");
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (key == null) {
            filterChain.doFilter(request, response);
            return;
        }

        String rawIp = request.getHeader(HEADER_CLIENT_IP);
        String rawSig = request.getHeader(HEADER_CLIENT_IP_SIG);
        String verifiedIp = verifyClientIp(rawIp, rawSig);
        if (verifiedIp == null) {
            filterChain.doFilter(request, response);
            return;
        }

        HttpServletRequest wrapped =
                new HttpServletRequestWrapper(request) {
                    @Override
                    public String getRemoteAddr() {
                        return verifiedIp;
                    }
                };
        filterChain.doFilter(wrapped, response);
    }

    private String verifyClientIp(String rawIp, String rawSig) {
        if (rawIp == null || rawIp.isBlank() || rawSig == null || rawSig.isBlank()) {
            return null;
        }
        String trimmedIp = rawIp.strip();
        String normalized = IpAddressNormalizer.normalize(trimmedIp);
        if (normalized == null) {
            return null;
        }
        String expectedSig = hmacHex(trimmedIp);
        String providedSig = rawSig.strip().toLowerCase(Locale.ROOT);
        if (!MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                providedSig.getBytes(StandardCharsets.UTF_8))) {
            return null;
        }
        return normalized;
    }

    private String hmacHex(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("Failed to verify proxy client IP HMAC.", exception);
        }
    }
}
