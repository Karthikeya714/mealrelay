package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.security.Totp;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** The "Account security" pages: turning two-factor sign-in on and off, and what is shown (once) and what never is. */
class AccountSecurityPagesTests extends NotificationTestBase {

    private static final Pattern SECRET = Pattern.compile("fw-semibold text-break mb-0\">([A-Z2-7]{32})<");

    @Test
    void everyRoleCanOpenThePageAndAnonymousVisitorsCannot() throws Exception {
        for (User user : List.of(saveUser(Role.DONOR), saveUser(Role.VOLUNTEER), saveUser(Role.ADMIN), saveRecipient(VerificationStatus.VERIFIED))) {
            mockMvc.perform(get("/account/security").with(signedIn(user))).andExpect(status().isOk())
                    .andExpect(content().string(containsString("Two-factor sign-in"))).andExpect(content().string(containsString("Turn on")));
        }
        mockMvc.perform(get("/account/security")).andExpect(status().is3xxRedirection());
    }

    @Test
    void turningItOnShowsTheSecretOnceAndTheRecoveryCodesOnceAndStoresNeitherInClear() throws Exception {
        User user = saveUser(Role.DONOR);

        MvcResult setup = mockMvc.perform(post("/account/security/mfa/start").with(csrf()).with(signedIn(user)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data:image/png;base64,"))).andReturn();
        Matcher match = SECRET.matcher(setup.getResponse().getContentAsString());
        assertThat(match.find()).isTrue();
        String secret = match.group(1);
        assertThat(users.findById(user.getId()).orElseThrow().getMfaSecret()).doesNotContain(secret);

        // a wrong code keeps it off
        mockMvc.perform(post("/account/security/mfa/confirm").with(csrf()).with(signedIn(user)).param("code", "000000"))
                .andExpect(redirectedUrl("/account/security")).andExpect(flash().attributeExists("error"));
        assertThat(users.findById(user.getId()).orElseThrow().isMfaEnabled()).isFalse();

        MvcResult done = mockMvc.perform(post("/account/security/mfa/confirm").with(csrf()).with(signedIn(user))
                        .param("code", Totp.code(secret, Totp.stepOf(clock.instant()))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Two-factor sign-in is on"))).andReturn();
        String html = done.getResponse().getContentAsString();
        Matcher codes = Pattern.compile("font-monospace\">([a-z2-9]{5}-[a-z2-9]{5})<").matcher(html);
        int count = 0;
        while (codes.find()) {
            count++;
        }
        assertThat(count).isEqualTo(8);

        // the overview afterwards shows the state, never the secret or the codes
        String overview = mockMvc.perform(get("/account/security").with(signedIn(user))).andReturn().getResponse().getContentAsString();
        assertThat(overview).contains("recovery code(s) left").doesNotContain(secret).doesNotContainPattern(">[a-z2-9]{5}-[a-z2-9]{5}<");
        mockMvc.perform(get("/account/security/mfa/confirm").with(signedIn(user))).andExpect(status().is4xxClientError()); // not an address that shows codes again
    }

    @Test
    void turningItOffNeedsThePasswordAndACurrentCode() throws Exception {
        User user = saveUser(Role.DONOR);
        MvcResult setup = mockMvc.perform(post("/account/security/mfa/start").with(csrf()).with(signedIn(user))).andReturn();
        Matcher match = SECRET.matcher(setup.getResponse().getContentAsString());
        assertThat(match.find()).isTrue();
        String secret = match.group(1);
        mockMvc.perform(post("/account/security/mfa/confirm").with(csrf()).with(signedIn(user)).param("code", Totp.code(secret, Totp.stepOf(clock.instant()))));
        clock.advance(Duration.ofSeconds(31));
        String current = Totp.code(secret, Totp.stepOf(clock.instant()));

        mockMvc.perform(post("/account/security/mfa/disable").with(csrf()).with(signedIn(user)).param("password", "wrong").param("code", current))
                .andExpect(redirectedUrl("/account/security")).andExpect(flash().attributeExists("error"));
        mockMvc.perform(post("/account/security/mfa/disable").with(csrf()).with(signedIn(user)).param("password", PASSWORD).param("code", "000000"))
                .andExpect(flash().attributeExists("error"));
        assertThat(users.findById(user.getId()).orElseThrow().isMfaEnabled()).isTrue();

        mockMvc.perform(post("/account/security/mfa/disable").with(csrf()).with(signedIn(user)).param("password", PASSWORD).param("code", current))
                .andExpect(flash().attributeExists("success"));
        assertThat(users.findById(user.getId()).orElseThrow().isMfaEnabled()).isFalse();
        mockMvc.perform(get("/account/security").with(signedIn(user))).andExpect(content().string(not(containsString("recovery code(s) left"))));
    }

    @Test
    void newRecoveryCodesNeedACurrentCodeAndAreShownOnce() throws Exception {
        User user = saveUser(Role.DONOR);
        var enrollment = mfa().beginEnrollment(user.getId());
        mfa().confirmEnrollment(user.getId(), Totp.code(enrollment.secret(), Totp.stepOf(clock.instant())));
        clock.advance(Duration.ofSeconds(31));

        mockMvc.perform(post("/account/security/mfa/recovery-codes").with(csrf()).with(signedIn(user)).param("code", "000000"))
                .andExpect(redirectedUrl("/account/security")).andExpect(flash().attributeExists("error"));
        String page = mockMvc.perform(post("/account/security/mfa/recovery-codes").with(csrf()).with(signedIn(user))
                        .param("code", Totp.code(enrollment.secret(), Totp.stepOf(clock.instant()))))
                .andExpect(status().isOk()).andExpect(content().string(containsString("New recovery codes"))).andReturn().getResponse().getContentAsString();
        assertThat(page).contains("shown only this once");
    }

    @org.springframework.beans.factory.annotation.Autowired
    private MfaService mfaService;

    private MfaService mfa() {
        return mfaService;
    }
}
