package com.mealrelay.service.mail;

/** Sends one plain-text e-mail. Implementations must not throw for an unreachable mail server: they report it by exception and the caller decides. */
public interface MailGateway {

    /** A message to one recipient. The body may contain a one-time link, so it must never be logged outside development. */
    record OutgoingMail(String to, String subject, String text) {
    }

    /** @throws MailSendException if the message could not be handed to the mail server */
    void send(OutgoingMail mail);

    /** The mail server did not accept the message. */
    class MailSendException extends RuntimeException {
        public MailSendException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
