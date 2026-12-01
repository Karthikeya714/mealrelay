package com.mealrelay.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Profile "demo" only: fills an empty installation with fictional data (see {@link DemoDataSeeder}). The password
 * for the demo accounts comes from MEALRELAY_DEMO_PASSWORD and has no default. Refuses to run together with the
 * production profile.
 */
@Component
@Profile("demo")
public class DemoDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataRunner.class);

    private final DemoDataSeeder seeder;
    private final String password;

    public DemoDataRunner(DemoDataSeeder seeder, Environment environment,
                          @Value("${MEALRELAY_DEMO_PASSWORD:}") String password) {
        if (environment.acceptsProfiles(Profiles.of("prod"))) {
            throw new IllegalStateException("The demo profile must never be combined with the prod profile");
        }
        this.seeder = seeder;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (password.isBlank()) {
            throw new IllegalStateException("Set MEALRELAY_DEMO_PASSWORD (your own choice, at least 8 characters) "
                    + "to create the demo accounts");
        }
        log.info(seeder.seed(password)
                ? "Demo data created. Sign in as " + DemoDataSeeder.ADMIN_EMAIL + " with MEALRELAY_DEMO_PASSWORD"
                : "Demo data already present, nothing changed");
    }
}
