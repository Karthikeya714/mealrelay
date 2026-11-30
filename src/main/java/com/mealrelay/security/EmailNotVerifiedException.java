package com.mealrelay.security;

import org.springframework.security.authentication.AccountStatusException;

/** The password was right but the e-mail address has not been verified yet. Raised only after the password check. */
public class EmailNotVerifiedException extends AccountStatusException {

    public EmailNotVerifiedException() {
        super("E-mail address not verified");
    }
}
