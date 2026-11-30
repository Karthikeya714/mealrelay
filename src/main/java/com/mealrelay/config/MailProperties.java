package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outgoing e-mail (prefix {@code mealrelay.mail}).
 *
 * @param mode          {@code smtp} sends real e-mail through the SMTP server configured with {@code spring.mail.*}.
 *                      {@code log} only writes the message (links included) to the application log: for development
 *                      only, and refused outside the dev and test profiles
 * @param from          the sender address (required for smtp)
 * @param sendAfterCommit true (always, outside the automated tests): a message is sent only after the database change
 *                      that caused it has been committed, so a rolled-back request never sends a working link
 * @param publicBaseUrl the address people use to reach this site, for example {@code https://mealrelay.example}. Links
 *                      in e-mails are built from it and never from the incoming request, because a request's Host header
 *                      can be forged to make a reset link point at an attacker's site. Required for smtp
 */
@ConfigurationProperties(prefix = "mealrelay.mail")
public record MailProperties(
        @DefaultValue("smtp") String mode,
        @DefaultValue("") String from,
        @DefaultValue("") String publicBaseUrl,
        @DefaultValue("true") boolean sendAfterCommit) {
}
