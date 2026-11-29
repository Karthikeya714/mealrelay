package com.mealrelay.exception;

import java.util.Map;

/** Registration input broke one or more rules. Keys are form field names. */
public class RegistrationValidationException extends RuntimeException {

    private final transient Map<String, String> errors;

    public RegistrationValidationException(Map<String, String> errors) {
        super("Registration data is invalid");
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
