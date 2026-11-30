package com.mealrelay.exception;

/**
 * An account-security request could not be carried out (a link that is not valid, a code that is wrong, a password that
 * breaks the rules). The message is written for the person and never reveals whether an account exists.
 */
public class AccountSecurityException extends RuntimeException {

    public AccountSecurityException(String message) {
        super(message);
    }
}
