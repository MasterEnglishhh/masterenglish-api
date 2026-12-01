package com.masterenglish.api.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class AiPropertiesTests {
    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(BindingConfig.class);

    @Test
    void malformedOptionalProviderLimitDoesNotPreventCoreConfigurationFromStarting() {
        runner.withPropertyValues("masterenglish.ai.max-response-bytes=not-a-number")
                .run(
                        context -> {
                            assertThat(context).hasNotFailed();
                            assertThat(context.getBean(AiProperties.class).maxResponseBytes())
                                    .isEqualTo(65_536);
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

    @Configuration
    @EnableConfigurationProperties(AiProperties.class)
    static class BindingConfig {}
}
