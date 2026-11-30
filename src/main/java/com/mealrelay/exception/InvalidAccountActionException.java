package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** An administrator action on an account that is not allowed (suspending an administrator, yourself, or an already suspended account). */
@ResponseStatus(HttpStatus.CONFLICT)
public class InvalidAccountActionException extends RuntimeException {

    public InvalidAccountActionException(String message) {
        super(message);
    }
}
