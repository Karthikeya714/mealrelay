package com.mealrelay.service;

import com.mealrelay.config.AccountSecurityProperties;
import com.mealrelay.config.MailProperties;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.User;
import com.mealrelay.exception.AccountSecurityException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.EmailTokenStore;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.service.mail.MailGateway;
import com.mealrelay.service.mail.MailGateway.OutgoingMail;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * E-mail address verification and password reset.
 *
 * <p><b>Links.</b> A link carries a random 256-bit token after a "#" ({@code /verify-email#<token>}), which a browser
 * never sends to the server, so it is not in access logs; the page sends it in a form. Only the SHA-256 hash is stored,
 * a token works once and expires, and a newer token replaces older ones. A verification link does nothing when it is
 * merely opened (mail scanners open links): the person presses a button.
 *
 * <p><b>No account guessing.</b> Asking for a reset or a new verification e-mail gives the same answer whether or not
 * the address has an account, and e-mails to one account are spaced out.
 *
 * <p><b>Reset.</b> A reset changes the password, signs out every other session (the security stamp), and also proves
 * the address, so it verifies it. Two-factor sign-in, if on, stays on: a stolen mailbox alone is not enough. The links
 * are built from the configured public address, never from the request, so a forged Host header cannot redirect them.
 */
@Service
public class AccountEmailService {

    private static final Logger log = LoggerFactory.getLogger(AccountEmailService.class);

    private final UserRepository users;
    private final EmailTokenStore tokens;
    private final AuditLogRepository auditLogs;
    private final PasswordEncoder passwordEncoder;
    private final MailGateway mail;
    private final MailProperties mailProperties;
    private final AccountSecurityProperties properties;
    private final Clock clock;

    public AccountEmailService(UserRepository users, EmailTokenStore tokens, AuditLogRepository auditLogs,
                               PasswordEncoder passwordEncoder, MailGateway mail, MailProperties mailProperties,
                               AccountSecurityProperties properties, Clock clock) {
        this.users = users;
        this.tokens = tokens;
        this.auditLogs = auditLogs;
        this.passwordEncoder = passwordEncoder;
        this.mail = mail;
        this.mailProperties = mailProperties;
        this.properties = properties;
        this.clock = clock;
    }

    // ---------- verifying the address ----------

    /** Sends the first verification e-mail after registration. */
    @Transactional
    public void sendVerification(Long userId, String fallbackBaseUrl) {
        users.findById(userId).filter(u -> !u.isEmailVerified()).ifPresent(u -> issue(u, EmailTokenStore.VERIFY_EMAIL, fallbackBaseUrl));
    }

    /** "Send it again". Silent when the address is unknown, already verified, suspended or asked for too recently. */
    @Transactional
    public void resendVerification(String email, String fallbackBaseUrl) {
        findByEmail(email).filter(u -> u.isEnabled() && !u.isEmailVerified()).filter(u -> notTooSoon(u, EmailTokenStore.VERIFY_EMAIL))
                .ifPresent(u -> issue(u, EmailTokenStore.VERIFY_EMAIL, fallbackBaseUrl));
    }

    /** @return true if the address is now verified; false if the link is not valid, used or expired */
    @Transactional
    public boolean verify(String rawToken) {
        if (!HandoverTokens.hasValidShape(rawToken)) {
            return false;
        }
        Instant now = clock.instant();
        Optional<Long> userId = tokens.consume(HandoverTokens.hash(rawToken), EmailTokenStore.VERIFY_EMAIL, now);
        if (userId.isEmpty()) {
            return false;
        }
        User user = users.lockById(userId.get()).orElse(null);
        if (user == null) {
            return false;
        }
        user.markEmailVerified(now);
        users.saveAndFlush(user);
        auditLogs.save(new AuditLog(user, "EMAIL_VERIFIED", "User", user.getId(), "address verified"));
        log.info("User id={} verified the e-mail address", user.getId());
        return true;
    }

    // ---------- forgotten password ----------

    /** Sends a reset link if the address has an active account. Always looks the same to the caller. */
    @Transactional
    public void requestPasswordReset(String email, String fallbackBaseUrl) {
        findByEmail(email).filter(User::isEnabled).filter(u -> notTooSoon(u, EmailTokenStore.RESET_PASSWORD))
                .ifPresent(u -> issue(u, EmailTokenStore.RESET_PASSWORD, fallbackBaseUrl));
    }

    /**
     * Sets a new password with a reset link's token. The password is checked before the token is spent, so a mistyped
     * password does not use the link up.
     *
     * @throws AccountSecurityException with a message for the person: link not valid, or a password rule broken
     */
    @Transactional
    public void resetPassword(String rawToken, String password, String confirmation) {
        if (!HandoverTokens.hasValidShape(rawToken)) {
            throw invalidLink();
        }
        Instant now = clock.instant();
        String hash = HandoverTokens.hash(rawToken);
        Long userId = tokens.peek(hash, EmailTokenStore.RESET_PASSWORD, now).orElseThrow(AccountEmailService::invalidLink);
        User user = users.lockById(userId).filter(User::isEnabled).orElseThrow(AccountEmailService::invalidLink);
        if (password == null || !password.equals(confirmation)) {
            throw new AccountSecurityException("The two passwords do not match.");
        }
        PasswordPolicy.violation(password, user.getEmail()).ifPresent(message -> {
            throw new AccountSecurityException(message);
        });
        if (tokens.consume(hash, EmailTokenStore.RESET_PASSWORD, now).isEmpty()) {
            throw invalidLink(); // another request spent it first
        }
        user.changePassword(passwordEncoder.encode(password));
        user.markEmailVerified(now);
        users.saveAndFlush(user);
        tokens.invalidateOpen(userId, EmailTokenStore.RESET_PASSWORD, now);
        auditLogs.save(new AuditLog(user, "PASSWORD_RESET", "User", userId, "password reset with an e-mail link; other sessions signed out"));
        log.info("User id={} reset the password", userId);
        String address = user.getEmail();
        afterCommit(() -> send(new OutgoingMail(address, "Your MealRelay password was changed",
                "The password of your MealRelay account was just changed using a reset link, and you were signed out "
                        + "everywhere else.\n\nIf this was you, nothing more is needed.\nIf it was not you, reset your password "
                        + "again now from the sign-in page and contact the MealRelay administrators.")));
    }

    // ---------- helpers ----------

    private void issue(User user, String purpose, String fallbackBaseUrl) {
        Instant now = clock.instant();
        boolean verification = EmailTokenStore.VERIFY_EMAIL.equals(purpose);
        String token = HandoverTokens.newToken();
        tokens.invalidateOpen(user.getId(), purpose, now);
        Instant expires = verification ? now.plus(Duration.ofHours(properties.verificationHours()))
                : now.plus(Duration.ofMinutes(properties.resetMinutes()));
        tokens.create(user.getId(), purpose, HandoverTokens.hash(token), expires, now);
        String link = base(fallbackBaseUrl) + (verification ? "/verify-email#" : "/reset-password#") + token;
        String address = user.getEmail();
        String name = user.getDisplayName();
        OutgoingMail message = verification
                ? new OutgoingMail(address, "Confirm your MealRelay e-mail address",
                        "Hello " + name + ",\n\nPlease confirm your e-mail address to finish creating your MealRelay account:\n\n"
                                + link + "\n\nThe link works once and expires in " + properties.verificationHours() + " hours. "
                                + "If you did not register, ignore this message.")
                : new OutgoingMail(address, "Reset your MealRelay password",
                        "Hello " + name + ",\n\nSomeone asked to reset the password of this MealRelay account. To choose a new one, open:\n\n"
                                + link + "\n\nThe link works once and expires in " + properties.resetMinutes() + " minutes. "
                                + "If you did not ask for this, ignore this message: your password has not changed.");
        auditLogs.save(new AuditLog(user, verification ? "VERIFICATION_EMAIL_SENT" : "PASSWORD_RESET_REQUESTED", "User", user.getId(), null));
        afterCommit(() -> send(message));
    }

    private String base(String fallbackBaseUrl) {
        String configured = mailProperties.publicBaseUrl().trim();
        String base = configured.isEmpty() ? fallbackBaseUrl : configured;
        if (base == null || base.isBlank()) {
            throw new IllegalStateException("mealrelay.mail.public-base-url is not set");
        }
        return base.replaceAll("/+$", "");
    }

    private boolean notTooSoon(User user, String purpose) {
        Instant now = clock.instant();
        return tokens.latestCreatedAt(user.getId(), purpose)
                .map(last -> Duration.between(last, now).getSeconds() >= properties.resendSeconds()).orElse(true);
    }

    private Optional<User> findByEmail(String email) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() || normalized.length() > 254 ? Optional.empty() : users.findByEmail(normalized);
    }

    /** A message is sent only after the database change is committed, and a mail failure never fails the request. */
    private void afterCommit(Runnable action) {
        TransactionHooks.afterCommit(mailProperties.sendAfterCommit(), action);
    }

    private void send(OutgoingMail message) {
        try {
            mail.send(message);
        } catch (RuntimeException e) {
            // The person can ask again; the recipient and the link are not logged.
            log.warn("An account e-mail could not be sent ({})", e.getClass().getSimpleName());
        }
    }

    private static AccountSecurityException invalidLink() {
        return new AccountSecurityException("This link is not valid, was already used or has expired. Please ask for a new one.");
    }
}
