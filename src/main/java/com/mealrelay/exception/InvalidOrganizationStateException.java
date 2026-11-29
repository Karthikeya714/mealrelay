package com.mealrelay.exception;

/** An organization verification decision is not allowed in the organization's current state. */
public class InvalidOrganizationStateException extends RuntimeException {

    public InvalidOrganizationStateException(String message) {
        super(message);
    }
}
