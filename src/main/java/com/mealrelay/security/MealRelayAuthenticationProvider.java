package com.mealrelay.security;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * The normal password check, plus: an account whose e-mail address is not verified cannot sign in. The verification is
 * checked after the password, so the message "verify your e-mail" is only ever shown to someone who knew the password
 * and cannot be used to find out which addresses have accounts.
 */
public class MealRelayAuthenticationProvider extends DaoAuthenticationProvider {

    public MealRelayAuthenticationProvider(UserDetailsService userDetailsService, PasswordEncoder passwordEncoder) {
        super(userDetailsService);
        setPasswordEncoder(passwordEncoder);
    }

    @Override
    protected void additionalAuthenticationChecks(UserDetails userDetails, UsernamePasswordAuthenticationToken authentication)
            throws AuthenticationException {
        super.additionalAuthenticationChecks(userDetails, authentication);
        if (userDetails instanceof MealRelayUserDetails details && !details.isEmailVerified()) {
            throw new EmailNotVerifiedException();
        }
    }
}
