package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

class AiPropertiesTests {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(BindingConfig.class);

    @Test
    void malformedOptionalProviderLimitDoesNotPreventCoreConfigurationFromStarting() {
        runner.withPropertyValues(
                        "masterenglish.ai.enabled=true",
                        "masterenglish.ai.provider=mock",
                        "masterenglish.ai.allow-mock=true",
                        "masterenglish.ai.max-response-bytes=not-a-number")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context.getBean(AiProperties.class).isMock()).isFalse();
                            assertThat(context.getBean(AiProperties.class).enabled()).isFalse();
                        });
    }

    @Test
    void incompleteExternalProviderStaysUnavailableInsteadOfSelectingMock() {
        AiProperties properties =
                new AiProperties(
                        true,
                        "openai-compatible",
                        "",
                        "",
                        "https://provider.example.test/v1",
                        Duration.ofSeconds(3),
                        Duration.ofSeconds(15),
                        6_000,
                        1_000,
                        65_536,
                        false);

        assertThat(properties.isOpenAiCompatible()).isFalse();
        assertThat(properties.isMock()).isFalse();
    }

    @Test
    void rejectsProviderWithUnsafeTransportByLeavingItUnavailable() {
        AiProperties properties =
                new AiProperties(
                        true,
                        "openai-compatible",
                        "model",
                        "key",
                        "http://provider.example.test/v1",
                        Duration.ofSeconds(3),
                        Duration.ofSeconds(15),
                        6_000,
                        1_000,
                        65_536,
                        false);

        assertThat(properties.isOpenAiCompatible()).isFalse();
    }

    @Test
    void bindsExternalLimitsAndPricedBudgetFromTheSameSettings() {
        runner.withPropertyValues(
                        "masterenglish.ai.enabled=true",
                        "masterenglish.ai.provider=openai-compatible",
                        "masterenglish.ai.model=fixture-model",
                        "masterenglish.ai.api-key=synthetic-fixture-key",
                        "masterenglish.ai.base-url=https://provider.example.test/v1",
                        "masterenglish.ai.max-request-bytes=16000",
                        "masterenglish.ai.max-input-tokens=7000",
                        "masterenglish.ai.max-output-tokens=800",
                        "masterenglish.ai.max-pending-requests=12",
                        "masterenglish.ai.input-price-micros-per-million=100",
                        "masterenglish.ai.output-price-micros-per-million=200",
                        "masterenglish.ai.price-version=fixture-v1")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            var settings = context.getBean(AiProperties.class);
                            assertThat(settings.isOpenAiCompatible()).isTrue();
                            assertThat(settings.validBudget()).isTrue();
                            assertThat(settings.maxRequestBytes()).isEqualTo(16000);
                            assertThat(settings.maxInputTokens()).isEqualTo(7000);
                            assertThat(settings.maxOutputTokens()).isEqualTo(800);
                            assertThat(settings.maxPendingRequests()).isEqualTo(12);
                            assertThat(settings.inputPriceMicrosPerMillion()).isEqualTo(100L);
                            assertThat(settings.outputPriceMicrosPerMillion()).isEqualTo(200L);
                        });
    }

    @Configuration
    static class BindingConfig {
        @Bean
        AiProperties properties(Environment environment) {
            return AiProperties.bind(environment);
        }
    }
}
