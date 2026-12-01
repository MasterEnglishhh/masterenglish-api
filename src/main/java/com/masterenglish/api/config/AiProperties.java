package com.masterenglish.api.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Provider configuration. An incomplete configuration leaves only the AI feature unavailable. */
@ConfigurationProperties(value = "masterenglish.ai", ignoreInvalidFields = true)
public record AiProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String provider,
        @DefaultValue("") String model,
        @DefaultValue("") String apiKey,
        @DefaultValue("") String baseUrl,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("15s") Duration requestTimeout,
        @DefaultValue("6000") int maxInputTokens,
        @DefaultValue("1000") int maxOutputTokens,
        @DefaultValue("65536") int maxResponseBytes,
        @DefaultValue("false") boolean allowMock) {

    public AiProperties {
        provider = normalized(provider);
        model = normalized(model);
        apiKey = apiKey == null ? "" : apiKey.strip();
        baseUrl = normalized(baseUrl);
    }

    public boolean isMock() {
        return enabled && validLimits() && "mock".equals(provider) && allowMock;
    }

    public boolean isOpenAiCompatible() {
        if (!enabled
                || !validLimits()
                || !"openai-compatible".equals(provider)
                || model.isBlank()
                || apiKey.isBlank()) {
            return false;
        }
        try {
            URI uri = URI.create(baseUrl);
            return trustedTransport(uri)
                    && uri.getHost() != null
                    && uri.getUserInfo() == null
                    && uri.getRawQuery() == null
                    && uri.getRawFragment() == null;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static boolean trustedTransport(URI uri) {
        if ("https".equals(uri.getScheme())) {
            return true;
        }
        if (!"http".equals(uri.getScheme()) || uri.getHost() == null) {
            return false;
        }
        String host = uri.getHost().toLowerCase(java.util.Locale.ROOT);
        return "localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host);
    }

    public boolean validLimits() {
        return connectTimeout != null
                && requestTimeout != null
                && connectTimeout.isPositive()
                && requestTimeout.isPositive()
                && requestTimeout.compareTo(Duration.ofSeconds(20)) <= 0
                && maxInputTokens >= 1
                && maxInputTokens <= 100_000
                && maxOutputTokens >= 1
                && maxOutputTokens <= 10_000
                && maxResponseBytes >= 1_024
                && maxResponseBytes <= 1_048_576;
    }

    @Override
    public String toString() {
        return "AiProperties[enabled="
                + enabled
                + ", provider="
                + provider
                + ", model="
                + model
                + ", apiKey=REDACTED]";
    }

    private static String normalized(String value) {
        return value == null ? "" : value.strip();
    }
}
