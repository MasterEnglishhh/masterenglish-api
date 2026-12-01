package com.masterenglish.api.modules.aitutor.service.impl;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
class TutorBudget {
    final boolean enabled, masterEnabled, budgetConfigured;
    final int input, output, admission;
    final long inputPrice, outputPrice;
    final String version;

    TutorBudget(Environment env) {
        String prefix = "masterenglish.ai.";
        boolean mock = "mock".equals(env.getProperty(prefix + "provider", ""));
        input = (int) number(env, prefix + "max-input-tokens", 6000, 1000000);
        output = (int) number(env, prefix + "max-output-tokens", 1000, 100000);
        admission = (int) number(env, prefix + "max-pending-requests", 8, 128);
        inputPrice =
                mock
                        ? 0
                        : number(
                                env, prefix + "input-price-micros-per-million", -1, 1000000000000L);
        outputPrice =
                mock
                        ? 0
                        : number(
                                env,
                                prefix + "output-price-micros-per-million",
                                -1,
                                1000000000000L);
        version = mock ? "mock-zero" : env.getProperty(prefix + "price-version", "");
        masterEnabled = "true".equalsIgnoreCase(env.getProperty(prefix + "enabled", "false"));
        budgetConfigured =
                input > 0
                        && output > 0
                        && admission > 0
                        && inputPrice >= 0
                        && outputPrice >= 0
                        && !version.isBlank()
                        && version.length() <= 80;
        enabled = masterEnabled && budgetConfigured;
    }

    private static long number(Environment env, String key, long fallback, long max) {
        try {
            long n = Long.parseLong(env.getProperty(key, Long.toString(fallback)));
            return n >= 0 && n <= max ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
