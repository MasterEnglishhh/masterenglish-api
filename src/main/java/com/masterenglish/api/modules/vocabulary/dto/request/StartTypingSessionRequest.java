package com.masterenglish.api.modules.vocabulary.dto.request;

import java.util.UUID;

public record StartTypingSessionRequest(UUID deckId, String mode, String difficulty) {}
