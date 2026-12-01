package com.mealrelay.config;

import com.mealrelay.service.mail.LogMailGateway;
import com.mealrelay.service.mail.MailGateway;
import com.mealrelay.service.mail.SmtpMailGateway;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.mail.javamail.JavaMailSender;

/** Chooses how e-mail is sent, and stops the application at start-up if the choice is unsafe or incomplete. */
@Configuration
public class MailConfig {

    @Bean
    MailGateway mailGateway(MailProperties properties, ObjectProvider<JavaMailSender> sender, Environment environment) {
        String mode = properties.mode().trim().toLowerCase(Locale.ROOT);
        switch (mode) {
            case "log":
                if (!environment.acceptsProfiles(Profiles.of("dev", "test", "demo"))) {
                    throw new IllegalStateException("mealrelay.mail.mode=log writes one-time links to the log and is only "
                            + "allowed in the dev, test and demo profiles. Use mode=smtp.");
                }
                return new LogMailGateway();
            case "smtp":
                JavaMailSender mailSender = sender.getIfAvailable();
                boolean noHost = environment.getProperty("spring.mail.host", "").isBlank();
                if (mailSender == null || noHost || properties.from().isBlank() || properties.publicBaseUrl().isBlank()) {
                    throw new IllegalStateException("mealrelay.mail.mode=smtp needs spring.mail.host (SPRING_MAIL_HOST), "
                            + "mealrelay.mail.from (MEALRELAY_MAIL_FROM) and mealrelay.mail.public-base-url "
                            + "(MEALRELAY_PUBLIC_BASE_URL). For development set MEALRELAY_MAIL_MODE=log.");
                }
                return new SmtpMailGateway(mailSender, properties.from());
            default:
                throw new IllegalStateException("mealrelay.mail.mode must be smtp or log");
        }
    }
}
