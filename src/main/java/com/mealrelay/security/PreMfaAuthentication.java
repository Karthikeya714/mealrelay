package com.mealrelay.security;

import java.time.Instant;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * The state between a correct password and a correct second-step code. It carries only the user id and the time, and a
 * single authority that opens nothing but the code page; it is not a {@link MealRelayUserDetails}, so no page that needs
 * a role can mistake it for a signed-in person. {@link MfaPendingFilter} keeps it away from everything else.
 */
public class PreMfaAuthentication extends AbstractAuthenticationToken {

    private static final long serialVersionUID = 1L;
    public static final String AUTHORITY = "PRE_MFA";

    private final Long userId;
    private final Instant startedAt;

    public PreMfaAuthentication(Long userId, Instant startedAt) {
        super(List.of(new SimpleGrantedAuthority(AUTHORITY)));
        this.userId = userId;
        this.startedAt = startedAt;
        setAuthenticated(true);
    }

    public Long getUserId() {
        return userId;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public Object getPrincipal() {
        return userId;
    }
}
