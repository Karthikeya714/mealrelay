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
 * Production first-run: creates the first administrator from MEALRELAY_ADMIN_EMAIL and MEALRELAY_ADMIN_PASSWORD,
 * chosen by whoever deploys. Nothing is shipped or hardcoded. It acts only while no administrator exists, so the
 * variables can (and should) be removed after the first start. See docs/deployment.md.
 */
@Component
@Profile("prod")
public class ProductionAdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ProductionAdminBootstrapRunner.class);

    private final AdminBootstrapService bootstrapService;
    private final String email;
    private final String password;

    public ProductionAdminBootstrapRunner(AdminBootstrapService bootstrapService,
                                          @Value("${MEALRELAY_ADMIN_EMAIL:}") String email,
                                          @Value("${MEALRELAY_ADMIN_PASSWORD:}") String password) {
        this.bootstrapService = bootstrapService;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (email.isBlank() && password.isBlank()) {
            if (!bootstrapService.adminExists()) {
                log.warn("No administrator account exists. Set MEALRELAY_ADMIN_EMAIL and MEALRELAY_ADMIN_PASSWORD "
                        + "for one start to create the first one (docs/deployment.md).");
            }
            return;
        }
        if (email.isBlank() || password.isBlank()) {
            throw new IllegalStateException("Set both MEALRELAY_ADMIN_EMAIL and MEALRELAY_ADMIN_PASSWORD, or neither");
        }
        if (bootstrapService.createFirstAdminIfNone(email, password)) {
            log.info("First administrator created. Remove MEALRELAY_ADMIN_PASSWORD from the environment now.");
        } else {
            log.info("MEALRELAY_ADMIN_* ignored: an administrator already exists (or the email is taken). "
                    + "Remove these variables.");
        }
    }
}
