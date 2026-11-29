package com.masterenglish.api.common.validation;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import java.util.regex.Pattern;

/** Validates plain-text values against HTML tags/comments and disallowed control characters. */
public class NoHtmlValidator implements ConstraintValidator<NoHtml, CharSequence> {

    private static final Pattern HTML_TAG_OR_COMMENT =
            Pattern.compile(
                    "</?[a-zA-Z][a-zA-Z0-9-]*(?:[\\s/][^>]*)?>|<!--|<!doctype",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTROL_CHARS =
            Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    @Override
    public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
        if (value == null) {
            return true;
        }
        return !containsHtmlOrControlChars(value);
    }

    public static boolean containsHtmlOrControlChars(CharSequence value) {
        if (value == null) {
            return false;
        }
        return HTML_TAG_OR_COMMENT.matcher(value).find() || CONTROL_CHARS.matcher(value).find();
    }
}
