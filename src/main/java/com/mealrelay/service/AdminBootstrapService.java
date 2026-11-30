package com.mealrelay.service;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.repository.UserRepository;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first ADMIN account from values supplied by the caller. It holds no credentials
 * itself. Only the development runner calls it (see DevAdminBootstrapRunner).
 */
@Service
public class AdminBootstrapService {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapService.class);

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;

    public AdminBootstrapService(UserRepository users, PasswordEncoder passwordEncoder) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
    }

    /** @return true if an admin was created, false if that email already has an account */
    @Transactional
    public boolean createAdminIfAbsent(String email, String rawPassword) {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        PasswordPolicy.violation(rawPassword, normalized).ifPresent(message -> {
            throw new IllegalArgumentException("Admin bootstrap password rejected: " + message);
        });
        if (users.existsByEmail(normalized)) {
            return false;
        }
        User admin = new User(normalized, passwordEncoder.encode(rawPassword), "Administrator", Role.ADMIN);
        admin.markEmailVerified(java.time.Instant.now()); // set by whoever runs the server, so there is no mailbox to prove
        User saved = users.saveAndFlush(admin);
        log.info("Created admin account id={}", saved.getId());
        return true;
    }
}
