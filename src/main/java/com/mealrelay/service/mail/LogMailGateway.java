package com.mealrelay.service.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Development stand-in for a mail server: writes the message, with its link, to the application log so a developer can
 * click it. Chosen with {@code mealrelay.mail.mode=log} and refused outside the dev and test profiles, because the
 * log then holds working one-time links.
 */
public class LogMailGateway implements MailGateway {

    private static final Logger log = LoggerFactory.getLogger(LogMailGateway.class);

    @Override
    public void send(OutgoingMail mail) {
        log.info("DEV MAIL (not sent, log mode)\nTo: {}\nSubject: {}\n\n{}", mail.to(), mail.subject(), mail.text());
    }
}
