package com.masterenglish.api.modules.practice.dto.request;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;

@PracticeSetQuery.ValidQuery
public record PracticeSetQuery(
        @Pattern(
                        regexp = "VOCABULARY|GRAMMAR|TOEIC",
                        message = "Category must be VOCABULARY, GRAMMAR, or TOEIC.")
                String category,
        @Min(value = 0, message = "Part number must be between 0 and 7.")
                @Max(value = 7, message = "Part number must be between 0 and 7.")
                Integer partNumber,
        @Pattern(regexp = "EASY|MEDIUM|HARD", message = "Difficulty must be EASY, MEDIUM, or HARD.")
                String difficulty,
        String q,
        UUID deckId) {

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = Validator.class)
    public @interface ValidQuery {
        String message() default "Invalid practice set query.";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};
    }

    public static final class Validator
            implements ConstraintValidator<ValidQuery, PracticeSetQuery> {

        @Override
        public boolean isValid(PracticeSetQuery query, ConstraintValidatorContext context) {
            if (query == null) {
                return true;
            }
            boolean valid = true;
            if (query.partNumber() != null && !"TOEIC".equals(query.category())) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(
                                "Part number is only allowed when category is TOEIC.")
                        .addPropertyNode("partNumber")
                        .addConstraintViolation();
                valid = false;
            }
            if (query.deckId() != null && !"VOCABULARY".equals(query.category())) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(
                                "Deck is only allowed when category is VOCABULARY.")
                        .addPropertyNode("deckId")
                        .addConstraintViolation();
                valid = false;
            }
            if (query.q() != null && query.q().trim().length() > 100) {
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(
                                "Search query must be at most 100 characters.")
                        .addPropertyNode("q")
                        .addConstraintViolation();
                valid = false;
            }
            return valid;
        }
    }
}
