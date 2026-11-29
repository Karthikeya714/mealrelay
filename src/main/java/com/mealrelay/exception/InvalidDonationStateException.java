package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The requested change is not allowed in the donation's current state. */
@ResponseStatus(HttpStatus.CONFLICT)
public class InvalidDonationStateException extends RuntimeException {

    public InvalidDonationStateException(String message) {
        super(message);
    }
}
