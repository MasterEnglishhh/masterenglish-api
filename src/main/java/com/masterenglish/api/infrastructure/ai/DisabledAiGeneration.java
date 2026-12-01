package com.masterenglish.api.infrastructure.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.masterenglish.api.common.ai.AiGeneration;
import java.util.UUID;

/** Fails closed when AI is switched off or its provider setup is incomplete. */
public class DisabledAiGeneration implements AiGeneration {
    @Override
    public boolean available() {
        return false;
    }

    @Override
    public Result generate(JsonNode context, String intent, UUID correlationId) {
        throw new Failure("AI_DISABLED", false, "AI Tutor is unavailable.");
    }
}
