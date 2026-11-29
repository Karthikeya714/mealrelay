package com.mealrelay.exception;

import java.util.Map;

/** Donation input broke one or more rules. Keys are form field names. */
public class DonationValidationException extends RuntimeException {

    private final transient Map<String, String> errors;

    public DonationValidationException(Map<String, String> errors) {
        super("Donation data is invalid: " + String.join("; ", errors.values()));
        this.errors = Map.copyOf(errors);
    }

    public Map<String, String> getErrors() {
        return errors;
    }
}
