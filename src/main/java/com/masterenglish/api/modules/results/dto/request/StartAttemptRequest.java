package com.masterenglish.api.modules.results.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

public record StartAttemptRequest(
        @NotNull @Valid SourceRequest source,
        @JsonDeserialize(using = StartAttemptRequest.QuestionCountDeserializer.class)
                Integer questionCount,
        @Pattern(regexp = "PRACTICE|EXAM", message = "Mode must be PRACTICE or EXAM.") String mode,
        Integer timeLimitSeconds) {
    public StartAttemptRequest(SourceRequest source, Integer questionCount, String mode) {
        this(source, questionCount, mode, null);
    }

    static class QuestionCountDeserializer extends ValueDeserializer<Integer> {
        @Override
        public Integer deserialize(JsonParser parser, DeserializationContext context) {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(
                        Integer.class, "questionCount must be an integer.");
            }
            return parser.getIntValue();
        }
    }
}
