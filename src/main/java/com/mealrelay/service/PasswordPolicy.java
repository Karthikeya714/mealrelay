package com.mealrelay.service;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Password rules. Length matters more than character mix. The upper limit exists because BCrypt
 * only uses the first 72 bytes: a longer password would silently be truncated.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    public static final int MAX_BYTES = 72;

    private PasswordPolicy() {
    }

    /** Returns the first rule the password breaks, or empty if it is acceptable. */
    public static Optional<String> violation(String password, String email) {
        if (password == null || password.isBlank()) {
            return Optional.of("Please choose a password");
        }
        if (password.length() < MIN_LENGTH) {
            return Optional.of("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            return Optional.of("Password is too long (at most " + MAX_BYTES + " bytes)");
        }
        if (email != null && password.equalsIgnoreCase(email.trim())) {
            return Optional.of("Password must not be the same as your email");
        }
        return Optional.empty();
    }
}
