package com.mealrelay.config;

import com.mealrelay.service.AdminBootstrapService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Development-only: creates an admin at startup when DEV_ADMIN_EMAIL and DEV_ADMIN_PASSWORD are set
 * in the environment or the local .env file. Nothing is hardcoded. The bean exists only under the
 * "dev" profile, so it cannot run in test or production profiles.
 */
@Component
@Profile("dev")
public class DevAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DevAdminBootstrapRunner.class);

    private final AdminBootstrapService bootstrapService;
    private final String email;
    private final String password;

    public DevAdminBootstrapRunner(AdminBootstrapService bootstrapService,
                                   @Value("${DEV_ADMIN_EMAIL:}") String email,
                                   @Value("${DEV_ADMIN_PASSWORD:}") String password) {
        this.bootstrapService = bootstrapService;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            log.info("No dev admin configured (set DEV_ADMIN_EMAIL and DEV_ADMIN_PASSWORD to create one)");
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Set both DEV_ADMIN_EMAIL and DEV_ADMIN_PASSWORD, or neither");
        }
        boolean created = bootstrapService.createAdminIfAbsent(email, password);
        log.info(created ? "Dev admin account created" : "Dev admin account already exists");
    }
}
