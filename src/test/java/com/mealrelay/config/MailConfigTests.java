package com.mealrelay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mealrelay.service.mail.LogMailGateway;
import com.mealrelay.service.mail.MailGateway.MailSendException;
import com.mealrelay.service.mail.MailGateway.OutgoingMail;
import com.mealrelay.service.mail.SmtpMailGateway;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;

/** How e-mail is chosen at start-up: refuses unsafe or incomplete settings; and what the SMTP sender hands over. */
class MailConfigTests {

    private final MailConfig config = new MailConfig();

    @SuppressWarnings("unchecked")
    private static ObjectProvider<JavaMailSender> provider(JavaMailSender sender) {
        ObjectProvider<JavaMailSender> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(sender);
        return provider;
    }

    private static MockEnvironment profiles(String... active) {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles(active);
        env.setProperty("spring.mail.host", "smtp.example.test");
        return env;
    }

    private static MockEnvironment withoutMailHost() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        return env;
    }

    private static MailProperties props(String mode, String from, String base) {
        return new MailProperties(mode, from, base, true);
    }

    @Test
    void logModeIsOnlyAllowedInDevelopmentTestsAndTheDemo() {
        assertThat(config.mailGateway(props("log", "", ""), provider(null), profiles("dev"))).isInstanceOf(LogMailGateway.class);
        assertThat(config.mailGateway(props("LOG", "", ""), provider(null), profiles("test"))).isInstanceOf(LogMailGateway.class);
        assertThat(config.mailGateway(props("log", "", ""), provider(null), profiles("demo"))).isInstanceOf(LogMailGateway.class);
        assertThatThrownBy(() -> config.mailGateway(props("log", "", ""), provider(null), profiles("prod")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("only allowed in the dev, test and demo profiles");
        assertThatThrownBy(() -> config.mailGateway(props("log", "", ""), provider(null), profiles()))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void smtpModeNeedsAMailServerASenderAndAPublicAddress() {
        JavaMailSender sender = mock(JavaMailSender.class);

        assertThat(config.mailGateway(props("smtp", "noreply@mealrelay.example", "https://mealrelay.example"), provider(sender), profiles("prod")))
                .isInstanceOf(SmtpMailGateway.class);
        for (MailProperties incomplete : new MailProperties[]{props("smtp", "", "https://x.example"), props("smtp", "a@x.example", ""),
                props("smtp", "  ", "  ")}) {
            assertThatThrownBy(() -> config.mailGateway(incomplete, provider(sender), profiles("prod")))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("MEALRELAY_PUBLIC_BASE_URL");
        }
        assertThatThrownBy(() -> config.mailGateway(props("smtp", "a@x.example", "https://x.example"), provider(sender), withoutMailHost()))
                .as("a mail sender exists but its host is blank").isInstanceOf(IllegalStateException.class).hasMessageContaining("SPRING_MAIL_HOST");
        assertThatThrownBy(() -> config.mailGateway(props("smtp", "a@x.example", "https://x.example"), provider(null), profiles("prod")))
                .as("no mail sender at all").isInstanceOf(IllegalStateException.class).hasMessageContaining("SPRING_MAIL_HOST");
    }

    @Test
    void anUnknownModeStopsTheApplication() {
        assertThatThrownBy(() -> config.mailGateway(props("carrier-pigeon", "", ""), provider(null), profiles("dev")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theSmtpSenderHandsOverTheMessageAndTurnsAFailureIntoOurOwnException() {
        JavaMailSender sender = mock(JavaMailSender.class);
        SmtpMailGateway gateway = new SmtpMailGateway(sender, "noreply@mealrelay.example");

        gateway.send(new OutgoingMail("asha@example.test", "Subject", "Body with a link"));

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(sent.capture());
        assertThat(sent.getValue().getFrom()).isEqualTo("noreply@mealrelay.example");
        assertThat(sent.getValue().getTo()).containsExactly("asha@example.test");
        assertThat(sent.getValue().getSubject()).isEqualTo("Subject");
        assertThat(sent.getValue().getText()).isEqualTo("Body with a link");

        doThrow(new org.springframework.mail.MailSendException("Mail server connection failed: smtp.secret.example")).when(sender).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> gateway.send(new OutgoingMail("asha@example.test", "S", "Secret body")))
                .isInstanceOf(MailSendException.class).hasMessageNotContaining("Secret body");
    }

    @Test
    void theAccountSecuritySettingsRejectNonsense() {
        assertThatThrownBy(() -> new AccountSecurityProperties(0, 30, 60, 5, 15, 10, "", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountSecurityProperties(24, 30, 60, 0, 15, 10, "", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AccountSecurityProperties(24, 30, -1, 5, 15, 10, "", "x")).isInstanceOf(IllegalArgumentException.class);
        assertThat(new AccountSecurityProperties(24, 30, 0, 5, 15, 10, "", "x").resendSeconds()).isZero();
    }
}
