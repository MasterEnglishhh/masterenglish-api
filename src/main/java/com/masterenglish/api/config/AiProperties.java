package com.masterenglish.api.config;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.core.env.Environment;

/** Provider configuration. An incomplete configuration leaves only the AI feature unavailable. */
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
        @DefaultValue("false") boolean allowMock,
        @DefaultValue("32768") int maxRequestBytes,
        @DefaultValue("8") int maxPendingRequests,
        @DefaultValue("-1") long inputPriceMicrosPerMillion,
        @DefaultValue("-1") long outputPriceMicrosPerMillion,
        @DefaultValue("") String priceVersion) {

    static AiProperties bind(Environment environment) {
        try {
            return Binder.get(environment)
                    .bind("masterenglish.ai", AiProperties.class)
                    .orElseGet(AiProperties::disabled);
        } catch (BindException invalid) {
            // Do not log raw property values. The HTTP API can start with AI disabled.
            return disabled();
        }
    }

    private static AiProperties disabled() {
        return new AiProperties(
                false,
                "",
                "",
                "",
                "",
                Duration.ofSeconds(3),
                Duration.ofSeconds(15),
                6000,
                1000,
                65536,
                false);
    }

    public AiProperties(
            boolean enabled,
            String provider,
            String model,
            String apiKey,
            String baseUrl,
            Duration connectTimeout,
            Duration requestTimeout,
            int maxInputTokens,
            int maxOutputTokens,
            int maxResponseBytes,
            boolean allowMock) {
        this(
                enabled,
                provider,
                model,
                apiKey,
                baseUrl,
                connectTimeout,
                requestTimeout,
                maxInputTokens,
                maxOutputTokens,
                maxResponseBytes,
                allowMock,
                32768,
                8,
                -1,
                -1,
                "");
    }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    public AiProperties {
        provider = normalized(provider);
        model = normalized(model);
        apiKey = apiKey == null ? "" : apiKey.strip();
        baseUrl = normalized(baseUrl);
        priceVersion = normalized(priceVersion);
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
                && maxRequestBytes >= 1_024
                && maxRequestBytes <= 1_048_576
                && maxPendingRequests >= 1
                && maxPendingRequests <= 128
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

    public boolean validBudget() {
        return validLimits()
                && ("mock".equals(provider)
                        || ("openai-compatible".equals(provider)
                                && inputPriceMicrosPerMillion >= 0
                                && inputPriceMicrosPerMillion <= 1_000_000_000_000L
                                && outputPriceMicrosPerMillion >= 0
                                && outputPriceMicrosPerMillion <= 1_000_000_000_000L
                                && !priceVersion.isBlank()
                                && priceVersion.length() <= 80));
    }
}
