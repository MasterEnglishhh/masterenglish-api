package com.masterenglish.api.common.validation;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Rejects HTML tags, comments, doctype declarations, and ASCII control characters. */
@Documented
@Constraint(validatedBy = NoHtmlValidator.class)
@Target({
    ElementType.FIELD,
    ElementType.METHOD,
    ElementType.PARAMETER,
    ElementType.ANNOTATION_TYPE,
    ElementType.TYPE_USE,
    ElementType.RECORD_COMPONENT
})
@Retention(RetentionPolicy.RUNTIME)
public @interface NoHtml {
    String message() default "Must not contain HTML tags or control characters.";

    Class<?>[] groups() default {};

    Class<? extends Payload>[] payload() default {};
}
