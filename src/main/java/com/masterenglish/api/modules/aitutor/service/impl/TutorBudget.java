package com.masterenglish.api.modules.aitutor.service.impl;

import com.masterenglish.api.config.AiProperties;
import org.springframework.stereotype.Component;

@Component
class TutorBudget {
    final boolean enabled, masterEnabled, budgetConfigured;
    final int input, output, admission;
    final long inputPrice, outputPrice;
    final String version;

    TutorBudget(AiProperties properties) {
        boolean mock = "mock".equals(properties.provider());
        input = properties.maxInputTokens();
        output = properties.maxOutputTokens();
        admission = properties.maxPendingRequests();
        inputPrice = mock ? 0 : properties.inputPriceMicrosPerMillion();
        outputPrice = mock ? 0 : properties.outputPriceMicrosPerMillion();
        version = mock ? "mock-zero" : properties.priceVersion();
        masterEnabled = properties.enabled();
        budgetConfigured = properties.validBudget();
        enabled = masterEnabled && budgetConfigured;
    }
}
