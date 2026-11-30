package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A complaint or a review of one that cannot be accepted (missing text, a move that is not allowed, too many open). */
@ResponseStatus(HttpStatus.CONFLICT)
public class InvalidComplaintException extends RuntimeException {

    public InvalidComplaintException(String message) {
        super(message);
    }
}
