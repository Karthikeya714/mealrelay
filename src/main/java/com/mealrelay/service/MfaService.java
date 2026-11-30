package com.mealrelay.service;

import com.mealrelay.config.AccountSecurityProperties;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.User;
import com.mealrelay.exception.AccountSecurityException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.RecoveryCodeStore;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.security.SecretBox;
import com.mealrelay.security.Totp;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Two-factor sign-in with an authenticator app (time-based codes) and one-time recovery codes.
 *
 * <p><b>Secrets.</b> The authenticator secret is encrypted ({@link SecretBox}) before it is stored and bound to the user
 * id. Without an encryption key in the configuration two-factor sign-in is simply not offered; the secret is never
 * stored in clear. Recovery codes are stored as hashes and work once.
 *
 * <p><b>Guessing.</b> A six-digit code can be guessed, so the second step is limited: after
 * {@code mfaMaxAttempts} wrong codes in a row it is locked for {@code mfaLockMinutes}, even for a correct code. The
 * counter is changed under a row lock, so parallel requests cannot all get their guesses in. A code from a time step
 * that was already accepted is refused, so a code seen over a shoulder cannot be used again.
 */
@Service
public class MfaService {

    private static final Logger log = LoggerFactory.getLogger(MfaService.class);
    private static final String CODE_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final int RECOVERY_CODES = 8;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** What a person needs to add the account to an authenticator app. */
    public record Enrollment(String secret, String otpauthUri) {
    }

    /** The outcome of a second-step attempt. */
    public enum Result { OK, RECOVERY_CODE_USED, WRONG, LOCKED }

    private final UserRepository users;
    private final RecoveryCodeStore recoveryCodes;
    private final AuditLogRepository auditLogs;
    private final PasswordEncoder passwordEncoder;
    private final SecretBox secretBox;
    private final AccountSecurityProperties properties;
    private final Clock clock;

    public MfaService(UserRepository users, RecoveryCodeStore recoveryCodes, AuditLogRepository auditLogs,
                      PasswordEncoder passwordEncoder, SecretBox secretBox, AccountSecurityProperties properties, Clock clock) {
        this.users = users;
        this.recoveryCodes = recoveryCodes;
        this.auditLogs = auditLogs;
        this.passwordEncoder = passwordEncoder;
        this.secretBox = secretBox;
        this.properties = properties;
        this.clock = clock;
    }

    public boolean isAvailable() {
        return secretBox.isAvailable();
    }

    /** Whether two-factor sign-in is on now (read from the database, not from the session). */
    @Transactional(readOnly = true)
    public boolean isEnabled(Long userId) {
        return users.findById(userId).map(User::isMfaEnabled).orElse(false);
    }

    @Transactional(readOnly = true)
    public int unusedRecoveryCodes(Long userId) {
        return recoveryCodes.countUnused(userId);
    }

    // ---------- turning it on ----------

    /** Makes a new secret and shows it once; two-factor stays off until {@link #confirmEnrollment} is given a good code. */
    @Transactional
    public Enrollment beginEnrollment(Long userId) {
        requireAvailable();
        User user = users.lockById(userId).filter(User::isEnabled).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (user.isMfaEnabled()) {
            throw new AccountSecurityException("Two-factor sign-in is already on.");
        }
        String secret = Totp.newSecret();
        user.startMfaEnrollment(secretBox.encrypt(secret, String.valueOf(userId)));
        users.saveAndFlush(user);
        return new Enrollment(secret, Totp.otpauthUri(properties.mfaIssuer(), user.getEmail(), secret));
    }

    /** Checks the first code, turns two-factor on and returns the recovery codes (shown once, never again). */
    // a refused attempt must still be counted, so it is not rolled back with the exception
    @Transactional(noRollbackFor = AccountSecurityException.class)
    public List<String> confirmEnrollment(Long userId, String code) {
        requireAvailable();
        User user = users.lockById(userId).filter(User::isEnabled).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (user.isMfaEnabled() || user.getMfaSecret() == null) {
            throw new AccountSecurityException("Start again: there is no pending setup.");
        }
        Instant now = clock.instant();
        if (isLocked(user, now)) {
            throw new AccountSecurityException("Too many wrong codes. Try again later.");
        }
        OptionalLong step = Totp.verify(secretBox.decrypt(user.getMfaSecret(), String.valueOf(userId)), clean(code), now, null);
        if (step.isEmpty()) {
            fail(user, now);
            throw new AccountSecurityException("That code is not right. Check the time on your phone and try the newest code.");
        }
        user.enableMfa(step.getAsLong());
        users.saveAndFlush(user);
        List<String> fresh = newRecoveryCodes(userId, now);
        auditLogs.save(new AuditLog(user, "MFA_ENABLED", "User", userId, null));
        log.info("User id={} turned on two-factor sign-in", userId);
        return fresh;
    }

    // ---------- the second step of signing in ----------

    /** Checks an authenticator code or a recovery code typed after the password. Wrong codes are counted. */
    @Transactional
    public Result verifyLogin(Long userId, String input) {
        User user = users.lockById(userId).filter(User::isEnabled).orElse(null);
        if (user == null || !user.isMfaEnabled()) {
            return Result.WRONG;
        }
        return check(user, input, clock.instant());
    }

    // ---------- turning it off and new recovery codes ----------

    /** Needs the password and a current code (or recovery code). */
    // a refused attempt must still be counted, so it is not rolled back with the exception
    @Transactional(noRollbackFor = AccountSecurityException.class)
    public void disable(Long userId, String password, String code) {
        User user = users.lockById(userId).filter(User::isEnabled).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (!user.isMfaEnabled()) {
            throw new AccountSecurityException("Two-factor sign-in is not on.");
        }
        Instant now = clock.instant();
        if (password == null || !passwordEncoder.matches(password, user.getPasswordHash())) {
            if (!isLocked(user, now)) {
                fail(user, now);
            }
            throw new AccountSecurityException("The password is not right.");
        }
        requireGoodCode(user, code, now);
        user.disableMfa();
        users.saveAndFlush(user);
        recoveryCodes.deleteAll(userId);
        auditLogs.save(new AuditLog(user, "MFA_DISABLED", "User", userId, null));
        log.info("User id={} turned off two-factor sign-in", userId);
    }

    /** Replaces all recovery codes (the old ones stop working). Needs a current code. */
    // a refused attempt must still be counted, so it is not rolled back with the exception
    @Transactional(noRollbackFor = AccountSecurityException.class)
    public List<String> regenerateRecoveryCodes(Long userId, String code) {
        User user = users.lockById(userId).filter(User::isEnabled).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (!user.isMfaEnabled()) {
            throw new AccountSecurityException("Two-factor sign-in is not on.");
        }
        Instant now = clock.instant();
        requireGoodCode(user, code, now);
        List<String> fresh = newRecoveryCodes(userId, now);
        auditLogs.save(new AuditLog(user, "MFA_RECOVERY_CODES_REPLACED", "User", userId, null));
        return fresh;
    }

    // ---------- helpers ----------

    private void requireGoodCode(User user, String code, Instant now) {
        Result result = check(user, code, now);
        if (result == Result.LOCKED) {
            throw new AccountSecurityException("Too many wrong codes. Try again later.");
        }
        if (result == Result.WRONG) {
            throw new AccountSecurityException("That code is not right.");
        }
    }

    /** The shared check. The user row is locked by the caller. */
    private Result check(User user, String input, Instant now) {
        if (isLocked(user, now)) {
            return Result.LOCKED;
        }
        String typed = clean(input);
        if (typed.matches("[0-9]{" + Totp.DIGITS + "}")) {
            OptionalLong step = Totp.verify(secretBox.decrypt(user.getMfaSecret(), String.valueOf(user.getId())), typed, now, user.getMfaLastStep());
            if (step.isPresent()) {
                user.acceptMfaStep(step.getAsLong());
                users.saveAndFlush(user);
                return Result.OK;
            }
        } else {
            String normalized = typed.replace("-", "");
            if (normalized.length() == 10 && normalized.chars().allMatch(c -> CODE_ALPHABET.indexOf(c) >= 0)
                    && recoveryCodes.consume(user.getId(), HandoverTokens.hash(normalized), now)) {
                user.clearMfaFailures();
                users.saveAndFlush(user);
                auditLogs.save(new AuditLog(user, "MFA_RECOVERY_CODE_USED", "User", user.getId(),
                        recoveryCodes.countUnused(user.getId()) + " left"));
                log.info("User id={} used a recovery code", user.getId());
                return Result.RECOVERY_CODE_USED;
            }
        }
        fail(user, now);
        return isLocked(user, now) ? Result.LOCKED : Result.WRONG;
    }

    private boolean isLocked(User user, Instant now) {
        return user.getMfaLockedUntil() != null && now.isBefore(user.getMfaLockedUntil());
    }

    private void fail(User user, Instant now) {
        boolean wasLocked = isLocked(user, now);
        user.recordMfaFailure(properties.mfaMaxAttempts(), now.plus(Duration.ofMinutes(properties.mfaLockMinutes())));
        users.saveAndFlush(user);
        if (!wasLocked && isLocked(user, now)) {
            auditLogs.save(new AuditLog(user, "MFA_LOCKED", "User", user.getId(), "too many wrong codes"));
            log.warn("Second step locked for user id={} after too many wrong codes", user.getId());
        }
    }

    private List<String> newRecoveryCodes(Long userId, Instant now) {
        List<String> shown = new ArrayList<>();
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < RECOVERY_CODES; i++) {
            StringBuilder code = new StringBuilder();
            for (int c = 0; c < 10; c++) {
                code.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
            shown.add(code.substring(0, 5) + "-" + code.substring(5));
            hashes.add(HandoverTokens.hash(code.toString()));
        }
        recoveryCodes.replaceAll(userId, hashes, now);
        return shown;
    }

    private static String clean(String input) {
        return input == null ? "" : input.replace(" ", "").trim().toLowerCase(Locale.ROOT);
    }

    private void requireAvailable() {
        if (!secretBox.isAvailable()) {
            throw new AccountSecurityException("Two-factor sign-in is not set up on this server.");
        }
    }
}
