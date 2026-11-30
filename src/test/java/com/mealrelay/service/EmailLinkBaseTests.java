package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.mealrelay.RecordingMailGateway;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Password-reset poisoning: if a link were built from the request's Host header, an attacker could ask for a reset for
 * someone else's address with a forged Host and the victim would receive a genuine e-mail whose link points at the
 * attacker's site. With a configured public address, the request is never used.
 */
@TestPropertySource(properties = "mealrelay.mail.public-base-url=https://mealrelay.example/")
class EmailLinkBaseTests extends NotificationTestBase {

    @Autowired
    private RecordingMailGateway mailbox;

    @Test
    void linksUseTheConfiguredAddressWhateverTheHostHeaderSays() throws Exception {
        mailbox.clear();
        User user = saveUser(Role.DONOR);

        mockMvc.perform(post("/forgot-password").with(csrf()).header("Host", "evil.example").header("X-Forwarded-Host", "evil.example")
                .with(request -> {
                    request.setServerName("evil.example");
                    return request;
                }).param("email", user.getEmail()));

        assertThat(mailbox.to(user.getEmail())).hasSize(1);
        String text = mailbox.to(user.getEmail()).get(0).text();
        assertThat(text).contains("https://mealrelay.example/reset-password#").doesNotContain("evil.example");
    }
}
