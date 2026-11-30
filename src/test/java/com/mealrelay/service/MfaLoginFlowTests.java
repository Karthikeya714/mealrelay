package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.security.Totp;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpSession;

/**
 * Signing in with two-factor sign-in on, through the real security chain: after the password nothing but the code page
 * is reachable, a right code completes the sign-in (with a fresh session id), wrong codes lock the step, and a slow
 * sign-in expires.
 */
class MfaLoginFlowTests extends NotificationTestBase {

    @Autowired
    private MfaService mfa;

    private User user;
    private String secret;
    private List<String> recoveryCodes;

    @BeforeEach
    void aUserWithTwoFactorOn() {
        user = saveUser(Role.DONOR);
        var enrollment = mfa.beginEnrollment(user.getId());
        secret = enrollment.secret();
        recoveryCodes = mfa.confirmEnrollment(user.getId(), code());
        clock.advance(Duration.ofSeconds(31));
    }

    private String code() {
        return Totp.code(secret, Totp.stepOf(clock.instant()));
    }

    /** Gives the password; the person is now half signed in. */
    private MockHttpSession passwordOnly() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(post("/login").with(csrf()).param("email", user.getEmail()).param("password", PASSWORD).session(session))
                .andExpect(redirectedUrl("/login/mfa"));
        return session;
    }

    @Test
    void afterThePasswordOnlyTheCodePageStaysReachable() throws Exception {
        MockHttpSession session = passwordOnly();

        for (String page : List.of("/donor/home", "/dashboard", "/notifications", "/account/security", "/activity", "/")) {
            mockMvc.perform(get(page).session(session)).andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/login/mfa"));
        }
        mockMvc.perform(post("/account/security/mfa/disable").session(session).with(csrf()).param("password", PASSWORD).param("code", code()))
                .andExpect(redirectedUrl("/login/mfa"));
        mockMvc.perform(get("/login/mfa").session(session)).andExpect(status().isOk()).andExpect(content().string(containsString("Enter your code")));
        mockMvc.perform(get("/css/mealrelay.css").session(session)).andExpect(status().isOk());
        assertThat(mfa.isEnabled(user.getId())).isTrue();
    }

    @Test
    void aWrongCodeShowsAMessageAndAStillNotSignedIn() throws Exception {
        MockHttpSession session = passwordOnly();

        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", "000000"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not right")));
        mockMvc.perform(get("/donor/home").session(session)).andExpect(redirectedUrl("/login/mfa"));
    }

    @Test
    void aRightCodeCompletesTheSignInWithANewSessionIdAndTheSavedPage() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mockMvc.perform(get("/donor/donations").session(session)).andExpect(redirectedUrl("http://localhost/login")); // remembers the wanted page
        mockMvc.perform(post("/login").with(csrf()).param("email", user.getEmail()).param("password", PASSWORD).session(session))
                .andExpect(redirectedUrl("/login/mfa"));
        String idBefore = session.getId();

        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", code()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("http://localhost/donor/donations?continue"));

        assertThat(session.getId()).as("a fresh session id after the second step").isNotEqualTo(idBefore);
        mockMvc.perform(get("/donor/home").session(session)).andExpect(status().isOk());
        mockMvc.perform(get("/login/mfa").session(session)).andExpect(status().isForbidden()); // nothing left to do there
    }

    @Test
    void withoutASavedPageTheCodeLeadsToTheDashboard() throws Exception {
        MockHttpSession session = passwordOnly();

        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", code())).andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void aRecoveryCodeSignsInOnceAndOnlyOnce() throws Exception {
        MockHttpSession first = passwordOnly();
        mockMvc.perform(post("/login/mfa").session(first).with(csrf()).param("code", recoveryCodes.get(0))).andExpect(redirectedUrl("/dashboard"));

        MockHttpSession second = passwordOnly();
        mockMvc.perform(post("/login/mfa").session(second).with(csrf()).param("code", recoveryCodes.get(0)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not right")));
    }

    @Test
    void fiveWrongCodesEndTheSignInAndLockTheStepEvenForTheRightCode() throws Exception {
        MockHttpSession session = passwordOnly();
        for (int i = 0; i < 4; i++) {
            mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", "000000")).andExpect(status().isOk());
        }
        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", "000000")).andExpect(redirectedUrl("/login?mfaLocked"));
        mockMvc.perform(get("/donor/home").session(session)).andExpect(redirectedUrl("http://localhost/login"));

        MockHttpSession again = passwordOnly();
        mockMvc.perform(post("/login/mfa").session(again).with(csrf()).param("code", code())).andExpect(redirectedUrl("/login?mfaLocked"));

        clock.advance(Duration.ofMinutes(16));
        MockHttpSession later = passwordOnly();
        mockMvc.perform(post("/login/mfa").session(later).with(csrf()).param("code", code())).andExpect(redirectedUrl("/dashboard"));
        mockMvc.perform(get("/login").param("mfaLocked", "")).andExpect(content().string(containsString("Too many wrong codes")));
    }

    @Test
    void aSlowSignInExpires() throws Exception {
        MockHttpSession session = passwordOnly();
        clock.advance(Duration.ofMinutes(11));

        mockMvc.perform(get("/login/mfa").session(session)).andExpect(redirectedUrl("/login?mfaExpired"));
        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", code())).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/donor/home").session(session)).andExpect(redirectedUrl("http://localhost/login"));
        mockMvc.perform(get("/login").param("mfaExpired", "")).andExpect(content().string(containsString("took too long")));
    }

    @Test
    void theCodeStepIsNotReachableWithoutThePasswordStep() throws Exception {
        mockMvc.perform(get("/login/mfa")).andExpect(redirectedUrl("http://localhost/login"));
        mockMvc.perform(post("/login/mfa").with(csrf()).param("code", code())).andExpect(redirectedUrl("http://localhost/login"));
        // a person who is fully signed in has nothing to do there either
        mockMvc.perform(post("/login/mfa").with(csrf()).with(signedIn(user)).param("code", code())).andExpect(status().isForbidden());
        mockMvc.perform(post("/login/mfa").param("code", code())).andExpect(status().isForbidden()); // no CSRF token
    }

    @Test
    void aPersonWithoutTwoFactorSignsInWithJustThePassword() throws Exception {
        User plain = saveUser(Role.VOLUNTEER);

        mockMvc.perform(post("/login").with(csrf()).param("email", plain.getEmail()).param("password", PASSWORD)).andExpect(redirectedUrl("/dashboard"));
    }

    @Test
    void aSuspendedPersonCannotFinishTheSecondStep() throws Exception {
        MockHttpSession session = passwordOnly();
        User admin = saveUser(Role.ADMIN);
        User stored = users.findById(user.getId()).orElseThrow();
        stored.suspend(admin, "test", clock.instant());
        users.saveAndFlush(stored);

        mockMvc.perform(post("/login/mfa").session(session).with(csrf()).param("code", code()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("not right")));
        mockMvc.perform(get("/donor/home").session(session)).andExpect(redirectedUrl("/login/mfa"));
    }
}
