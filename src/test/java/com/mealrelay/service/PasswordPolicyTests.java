package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PasswordPolicyTests {

    @Test
    void acceptsPasswordAtMinimumLength() {
        assertThat(PasswordPolicy.violation("abcdefgh", "a@example.test")).isEmpty();
    }

    @Test
    void rejectsNullBlankAndTooShort() {
        assertThat(PasswordPolicy.violation(null, "a@example.test")).isPresent();
        assertThat(PasswordPolicy.violation("          ", "a@example.test")).isPresent();
        assertThat(PasswordPolicy.violation("abcdefg", "a@example.test")).isPresent();
    }

    @Test
    void rejectsPasswordsBcryptWouldSilentlyTruncate() {
        assertThat(PasswordPolicy.violation("a".repeat(72), "a@example.test")).isEmpty();
        assertThat(PasswordPolicy.violation("a".repeat(73), "a@example.test")).isPresent();
        // 40 two-byte characters = 80 bytes although only 40 characters
        assertThat(PasswordPolicy.violation("é".repeat(40), "a@example.test")).isPresent();
    }

    @Test
    void rejectsPasswordEqualToEmailIgnoringCase() {
        assertThat(PasswordPolicy.violation("Person@Example.test", "person@example.test")).isPresent();
    }
}
