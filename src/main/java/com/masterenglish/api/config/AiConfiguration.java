package com.masterenglish.api.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.masterenglish.api.common.ai.AiGeneration;
import com.masterenglish.api.infrastructure.ai.DeterministicMockAiGeneration;
import com.masterenglish.api.infrastructure.ai.DisabledAiGeneration;
import com.masterenglish.api.infrastructure.ai.OpenAiCompatibleAiGeneration;
import java.net.http.HttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
public class AiConfiguration {

    @Bean
    AiProperties aiProperties(Environment environment) {
        return AiProperties.bind(environment);
    }

    @Bean
    AiGeneration aiGeneration(
            AiProperties properties, ObjectMapper objectMapper, Environment environment) {
        if (!properties.validBudget()) {
            return new DisabledAiGeneration();
        }
        if (properties.isMock() && isDevelopmentProfile(environment)) {
            return new DeterministicMockAiGeneration(properties.model(), objectMapper, properties);
        }
        if (properties.isOpenAiCompatible()
                && (properties.baseUrl().startsWith("https://")
                        || isDevelopmentProfile(environment))) {
            return new OpenAiCompatibleAiGeneration(
                    properties,
                    objectMapper,
                    HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build());
        }
        return new DisabledAiGeneration();
    }

    private static boolean isDevelopmentProfile(Environment environment) {
        for (String profile : environment.getActiveProfiles()) {
            if ("local".equals(profile) || "test".equals(profile)) {
                return true;
            }
        }
        return false;
    }
}
