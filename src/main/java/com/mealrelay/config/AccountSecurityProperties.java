package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for e-mail verification, password reset and two-factor sign-in (prefix {@code mealrelay.account-security}).
 *
 * @param verificationHours   how long a verification link works
 * @param resetMinutes        how long a password-reset link works
 * @param resendSeconds       the least time between two e-mails of the same kind to the same account
 * @param mfaMaxAttempts      wrong second-step codes in a row before the second step is locked
 * @param mfaLockMinutes      how long the second step stays locked
 * @param mfaPendingMinutes   how long a person may take between the password and the code
 * @param mfaEncryptionKey    base64 of 32 random bytes; encrypts authenticator secrets in the database. Empty: two-factor
 *                            sign-in is not available (nothing is stored in clear instead). Never commit it
 * @param mfaIssuer           the name an authenticator app shows
 */
@ConfigurationProperties(prefix = "mealrelay.account-security")
public record AccountSecurityProperties(
        @DefaultValue("24") int verificationHours,
        @DefaultValue("30") int resetMinutes,
        @DefaultValue("60") int resendSeconds,
        @DefaultValue("5") int mfaMaxAttempts,
        @DefaultValue("15") int mfaLockMinutes,
        @DefaultValue("10") int mfaPendingMinutes,
        @DefaultValue("") String mfaEncryptionKey,
        @DefaultValue("MealRelay") String mfaIssuer) {

    public AccountSecurityProperties {
        if (verificationHours < 1 || resetMinutes < 1 || resendSeconds < 0 || mfaMaxAttempts < 1 || mfaLockMinutes < 1
                || mfaPendingMinutes < 1) {
            throw new IllegalArgumentException("mealrelay.account-security settings must be positive");
        }
    }
}
