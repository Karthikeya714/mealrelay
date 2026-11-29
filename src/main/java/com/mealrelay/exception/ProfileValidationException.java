package com.mealrelay.exception;

import java.util.Map;

/** Recipient profile input broke one or more rules. Keys are form field names. */
public class ProfileValidationException extends RuntimeException {

    private final transient Map<String, String> errors;

    public ProfileValidationException(Map<String, String> errors) {
        super("Profile data is invalid: " + String.join("; ", errors.values()));
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
