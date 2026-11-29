package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The caller is not a verified recipient, so it may not act on donations. */
@ResponseStatus(HttpStatus.FORBIDDEN)
public class OrganizationNotVerifiedException extends RuntimeException {

    public OrganizationNotVerifiedException(String message) {
        super(message);
    }
}
