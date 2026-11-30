package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.authenticated;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.RecordingMailGateway;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.security.Totp;
import com.mealrelay.service.mail.MailGateway.OutgoingMail;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

/** E-mail verification and password reset, through the real security chain: who can sign in, what the e-mails hold, and the limits. */
class AccountEmailFlowTests extends NotificationTestBase {

    private static final String NEW_PASSWORD = "a-brand-new-passphrase";

    @Autowired
    private RecordingMailGateway mailbox;
    @Autowired
    private MfaService mfa;
    @Autowired
    private NamedParameterJdbcTemplate jdbc;

    @BeforeEach
    void emptyMailbox() {
        mailbox.clear();
    }

    private String register(String email) throws Exception {
        mockMvc.perform(post("/register").with(csrf()).param("displayName", "Asha Patel").param("email", email)
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD).param("role", "VOLUNTEER"))
                .andExpect(redirectedUrl("/login?registered"));
        return email;
    }

    private String lastToken(String email) {
        List<OutgoingMail> mails = mailbox.to(email);
        assertThat(mails).as("mails to " + email).isNotEmpty();
        return RecordingMailGateway.tokenIn(mails.get(mails.size() - 1));
    }

    private void signIn(String email, String password) throws Exception {
        mockMvc.perform(formLogin("/login").userParameter("email").user(email).password(password))
                .andExpect(redirectedUrl("/dashboard")).andExpect(authenticated().withUsername(email));
    }

    // ---------- verifying the address ----------

    @Test
    void registrationSendsALinkAndTheAccountCannotSignInUntilItIsUsed() throws Exception {
        String email = register(uniqueEmail("verify"));

        assertThat(mailbox.to(email)).hasSize(1);
        OutgoingMail mail = mailbox.to(email).get(0);
        String token = RecordingMailGateway.tokenIn(mail);
        assertThat(mail.subject()).contains("Confirm");
        assertThat(mail.text()).contains("/verify-email#" + token).doesNotContain("?token").doesNotContain(PASSWORD);

        mockMvc.perform(formLogin("/login").userParameter("email").user(email).password(PASSWORD))
                .andExpect(redirectedUrl("/login?unverified")).andExpect(unauthenticated());
        // the "not verified" message is only for someone who knows the password
        mockMvc.perform(formLogin("/login").userParameter("email").user(email).password("wrong-password-1"))
                .andExpect(redirectedUrl("/login?error"));
        mockMvc.perform(get("/login").param("unverified", "")).andExpect(content().string(containsString("not confirmed yet")));

        mockMvc.perform(post("/verify-email").with(csrf()).param("token", token)).andExpect(redirectedUrl("/login?verified"));
        signIn(email, PASSWORD);
        assertThat(auditLogs.findAll().stream().anyMatch(a -> "EMAIL_VERIFIED".equals(a.getAction()))).isTrue();
    }

    @Test
    void aVerificationLinkWorksOnceAndOpeningItChangesNothing() throws Exception {
        String email = register(uniqueEmail("once"));
        String token = lastToken(email);

        mockMvc.perform(get("/verify-email")).andExpect(status().isOk()); // a mail scanner opening the link
        mockMvc.perform(formLogin("/login").userParameter("email").user(email).password(PASSWORD)).andExpect(redirectedUrl("/login?unverified"));

        mockMvc.perform(post("/verify-email").with(csrf()).param("token", token)).andExpect(redirectedUrl("/login?verified"));
        mockMvc.perform(post("/verify-email").with(csrf()).param("token", token))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not valid")));
    }

    @Test
    void aVerificationLinkExpiresAfterTheConfiguredTimeAndAGarbageTokenIsRefused() throws Exception {
        String email = register(uniqueEmail("expire"));
        String token = lastToken(email);
        clock.advance(Duration.ofHours(25));

        mockMvc.perform(post("/verify-email").with(csrf()).param("token", token)).andExpect(status().isOk())
                .andExpect(content().string(containsString("expired")));
        for (String bad : new String[]{"", "short", "x".repeat(43), "\"><script>alert(1)</script>", "a".repeat(5000)}) {
            mockMvc.perform(post("/verify-email").with(csrf()).param("token", bad)).andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("<script>alert"))));
        }
        mockMvc.perform(post("/verify-email").with(csrf())).andExpect(status().isOk());
    }

    @Test
    void askingForANewLinkIsSilentThrottledAndReplacesTheOldLink() throws Exception {
        String email = register(uniqueEmail("resend"));
        String first = lastToken(email);
        mailbox.clear();

        // unknown address: the same answer, no mail
        mockMvc.perform(post("/verify-email/resend").with(csrf()).param("email", "nobody@example.test"))
                .andExpect(redirectedUrl("/login?verificationSent"));
        assertThat(mailbox.all()).isEmpty();
        // too soon after the first one
        mockMvc.perform(post("/verify-email/resend").with(csrf()).param("email", email)).andExpect(redirectedUrl("/login?verificationSent"));
        assertThat(mailbox.all()).isEmpty();

        clock.advance(Duration.ofSeconds(61));
        mockMvc.perform(post("/verify-email/resend").with(csrf()).param("email", email.toUpperCase())).andExpect(redirectedUrl("/login?verificationSent"));
        assertThat(mailbox.to(email)).hasSize(1);
        String second = lastToken(email);
        assertThat(second).isNotEqualTo(first);

        mockMvc.perform(post("/verify-email").with(csrf()).param("token", first)).andExpect(status().isOk())
                .andExpect(content().string(containsString("not valid")));
        mockMvc.perform(post("/verify-email").with(csrf()).param("token", second)).andExpect(redirectedUrl("/login?verified"));

        // an already verified address gets nothing
        clock.advance(Duration.ofSeconds(120));
        mailbox.clear();
        mockMvc.perform(post("/verify-email/resend").with(csrf()).param("email", email)).andExpect(redirectedUrl("/login?verificationSent"));
        assertThat(mailbox.all()).isEmpty();
    }

    @Test
    void onlyTheHashOfATokenIsStored() throws Exception {
        String email = register(uniqueEmail("hash"));
        String token = lastToken(email);

        List<String> hashes = jdbc.queryForList("select token_hash from email_tokens", Map.of(), String.class);

        assertThat(hashes).contains(HandoverTokens.hash(token)).doesNotContain(token);
    }

    @Test
    void aMailServerThatIsDownDoesNotBreakRegistrationOrTheForgotPasswordPage() throws Exception {
        mailbox.failFromNowOn();
        String email = register(uniqueEmail("down"));

        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", email)).andExpect(redirectedUrl("/login?resetRequested"));
        assertThat(users.existsByEmail(email)).isTrue();
    }

    // ---------- forgotten password ----------

    @Test
    void aResetLinkIsOnlySentToKnownActiveAccountsAndTheAnswerIsAlwaysTheSame() throws Exception {
        User user = saveUser(Role.DONOR);
        User suspended = saveUser(Role.DONOR);
        suspended.suspend(saveUser(Role.ADMIN), "test", clock.instant());
        users.saveAndFlush(suspended);

        for (String email : new String[]{user.getEmail(), "nobody@example.test", suspended.getEmail(), "", "not an address", "a".repeat(5000)}) {
            mockMvc.perform(post("/forgot-password").with(csrf()).param("email", email)).andExpect(redirectedUrl("/login?resetRequested"));
        }
        mockMvc.perform(post("/forgot-password").with(csrf())).andExpect(redirectedUrl("/login?resetRequested"));

        assertThat(mailbox.all()).hasSize(1);
        OutgoingMail mail = mailbox.to(user.getEmail()).get(0);
        assertThat(mail.subject()).contains("Reset");
        assertThat(mail.text()).contains("/reset-password#" + RecordingMailGateway.tokenIn(mail)).contains("30 minutes");
        mockMvc.perform(get("/login").param("resetRequested", "")).andExpect(content().string(containsString("If an account exists")));
    }

    @Test
    void resetLinksAreSpacedOutAndTheNewestReplacesTheOlder() throws Exception {
        User user = saveUser(Role.DONOR);
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        assertThat(mailbox.all()).as("second request within a minute").hasSize(1);
        String first = lastToken(user.getEmail());

        clock.advance(Duration.ofSeconds(61));
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        assertThat(mailbox.all()).hasSize(2);
        String second = lastToken(user.getEmail());

        mockMvc.perform(post("/reset-password").with(csrf()).param("token", first).param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not valid")));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", second).param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(redirectedUrl("/login?reset"));
    }

    @Test
    void aMistypedOrWeakPasswordDoesNotUseUpTheLinkAndASuccessChangesThePassword() throws Exception {
        User user = saveUser(Role.DONOR);
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        String token = lastToken(user.getEmail());
        mailbox.clear();

        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", NEW_PASSWORD).param("confirmPassword", "different"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("do not match")))
                .andExpect(content().string(containsString("value=\"" + token + "\"")));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", "short").param("confirmPassword", "short"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("at least 8")));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", user.getEmail()).param("confirmPassword", user.getEmail()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("same as your email")));

        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(redirectedUrl("/login?reset"));

        mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password(PASSWORD)).andExpect(redirectedUrl("/login?error"));
        signIn(user.getEmail(), NEW_PASSWORD);
        // a notice goes to the address, without the password
        assertThat(mailbox.to(user.getEmail())).hasSize(1);
        assertThat(mailbox.to(user.getEmail()).get(0).subject()).contains("changed");
        assertThat(mailbox.to(user.getEmail()).get(0).text()).doesNotContain(NEW_PASSWORD);
        // the link cannot be used a second time
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", "another-passphrase-2").param("confirmPassword", "another-passphrase-2"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not valid")));
        signIn(user.getEmail(), NEW_PASSWORD);
    }

    @Test
    void aResetLinkExpiresAfterThirtyMinutesAndGarbageIsRefusedWithoutEchoingIt() throws Exception {
        User user = saveUser(Role.DONOR);
        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        String token = lastToken(user.getEmail());

        clock.advance(Duration.ofMinutes(31));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", token).param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(status().isOk()).andExpect(content().string(containsString("expired")));
        signIn(user.getEmail(), PASSWORD);

        mockMvc.perform(post("/reset-password").with(csrf()).param("token", "\"><script>alert(1)</script>").param("password", NEW_PASSWORD)
                        .param("confirmPassword", NEW_PASSWORD))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("<script>alert"))));
        mockMvc.perform(post("/reset-password").with(csrf())).andExpect(status().isOk());
    }

    @Test
    void resettingThePasswordSignsOutEverySessionThatWasOpenBefore() throws Exception {
        User user = saveUser(Role.DONOR);
        MvcResult login = mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password(PASSWORD)).andReturn();
        MockHttpSession oldSession = (MockHttpSession) login.getRequest().getSession(false);
        mockMvc.perform(get("/donor/home").session(oldSession)).andExpect(status().isOk());

        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", lastToken(user.getEmail())).param("password", NEW_PASSWORD)
                .param("confirmPassword", NEW_PASSWORD));

        mockMvc.perform(get("/donor/home").session(oldSession)).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?suspended"));
        MockHttpSession newSession = (MockHttpSession) mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail())
                .password(NEW_PASSWORD)).andReturn().getRequest().getSession(false);
        mockMvc.perform(get("/donor/home").session(newSession)).andExpect(status().isOk());
    }

    @Test
    void aResetAlsoProvesTheAddressSoAnUnverifiedAccountCanSignInAfterwards() throws Exception {
        String email = register(uniqueEmail("both"));
        mailbox.clear();

        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", email));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", lastToken(email)).param("password", NEW_PASSWORD).param("confirmPassword", NEW_PASSWORD))
                .andExpect(redirectedUrl("/login?reset"));

        signIn(email, NEW_PASSWORD);
    }

    @Test
    void aResetDoesNotTurnOffTwoFactorSignIn() throws Exception {
        User user = saveUser(Role.DONOR);
        var enrollment = mfa.beginEnrollment(user.getId());
        mfa.confirmEnrollment(user.getId(), Totp.code(enrollment.secret(), Totp.stepOf(clock.instant())));

        mockMvc.perform(post("/forgot-password").with(csrf()).param("email", user.getEmail()));
        mockMvc.perform(post("/reset-password").with(csrf()).param("token", lastToken(user.getEmail())).param("password", NEW_PASSWORD)
                .param("confirmPassword", NEW_PASSWORD));

        mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password(NEW_PASSWORD))
                .andExpect(redirectedUrl("/login/mfa"));
    }

    @Test
    void theNewPagesArePublicAndTheTokenGoesIntoTheFormFromTheAddressFragment() throws Exception {
        mockMvc.perform(get("/forgot-password")).andExpect(status().isOk()).andExpect(content().string(containsString("Send the link")));
        mockMvc.perform(get("/reset-password")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/js/fragment-token.js"))).andExpect(content().string(containsString("name=\"token\"")));
        mockMvc.perform(get("/verify-email")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/js/fragment-token.js"))).andExpect(content().string(containsString("Confirm my email address")));
        mockMvc.perform(get("/login")).andExpect(content().string(containsString("Forgot your password?")));
    }
}
