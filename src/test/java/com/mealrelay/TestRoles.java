package com.mealrelay;

import java.util.function.Supplier;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/** Runs service calls from test setup with the given role in the session, then restores the previous session. */
public final class TestRoles {

    private TestRoles() {
    }

    public static <T> T as(String role, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + role));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    public static void run(String role, Runnable action) {
        as(role, () -> {
            action.run();
            return null;
        });
    }
}
