package com.mealrelay.security;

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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Registration, login and logout through the real security filter chain. */
class AuthFlowTests extends IntegrationTestBase {

    private MockHttpServletRequestBuilder registrationRequest(String email, String role) {
        return registrationRequest(email, role, PASSWORD);
    }

    private MockHttpServletRequestBuilder registrationRequest(String email, String role, String password) {
        return post("/register").with(csrf())
                .param("displayName", "Asha Patel")
                .param("email", email)
                .param("password", password)
                .param("confirmPassword", password)
                .param("role", role)
                .param("organizationName", "Hope Kitchen")
                .param("addressLine", "12 River Road")
                .param("city", "Pune");
    }

    // ---------- pages ----------

    @Test
    void loginAndRegisterPagesArePublic() throws Exception {
        mockMvc.perform(get("/login")).andExpect(status().isOk()).andExpect(view().name("login"));
        mockMvc.perform(get("/register")).andExpect(status().isOk()).andExpect(view().name("register"))
                .andExpect(content().string(containsString("Donor")))
                .andExpect(content().string(containsString("Recipient")))
                .andExpect(content().string(containsString("Volunteer")))
                .andExpect(content().string(not(containsString("Admin"))));
    }

    @Test
    void responsesCarryAContentSecurityPolicy() throws Exception {
        mockMvc.perform(get("/login"))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("default-src 'self'")));
    }

    // ---------- registration ----------

    @Test
    void registrationCreatesAccountAndRedirectsToLogin() throws Exception {
        String email = uniqueEmail("flow");

        mockMvc.perform(registrationRequest(email, "RECIPIENT"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?registered"));

        User created = users.findByEmail(email).orElseThrow();
        assertThat(created.getRole()).isEqualTo(Role.RECIPIENT);
        assertThat(created.getPasswordHash()).isNotEqualTo(PASSWORD);
    }

    @Test
    void registrationWithoutCsrfTokenIsForbidden() throws Exception {
        String email = uniqueEmail("nocsrf");

        mockMvc.perform(post("/register")
                        .param("displayName", "X").param("email", email)
                        .param("password", PASSWORD).param("confirmPassword", PASSWORD)
                        .param("role", "VOLUNTEER"))
                .andExpect(status().isForbidden());

        assertThat(users.existsByEmail(email)).isFalse();
    }

    @Test
    void postingRoleAdminDoesNotCreateAnAdmin() throws Exception {
        String email = uniqueEmail("evil");

        mockMvc.perform(registrationRequest(email, "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("form", "role"));

        assertThat(users.existsByEmail(email)).isFalse();
    }

    @Test
    void unknownRoleValueIsRejected() throws Exception {
        String email = uniqueEmail("unknownrole");

        mockMvc.perform(registrationRequest(email, "SUPERUSER"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "role"));

        assertThat(users.existsByEmail(email)).isFalse();
    }

    @Test
    void invalidRegistrationShowsErrorsAndNeverEchoesThePassword() throws Exception {
        String shortPassword = "abcdefg"; // 7 characters
        mockMvc.perform(registrationRequest(uniqueEmail("short"), "VOLUNTEER", shortPassword))
                .andExpect(status().isOk())
                .andExpect(view().name("register"))
                .andExpect(model().attributeHasFieldErrors("form", "password"))
                .andExpect(content().string(containsString("at least 8 characters")))
                .andExpect(content().string(not(containsString(shortPassword))));
    }

    @Test
    void duplicateEmailShowsFieldError() throws Exception {
        String email = uniqueEmail("dup");
        mockMvc.perform(registrationRequest(email, "VOLUNTEER")).andExpect(status().is3xxRedirection());

        mockMvc.perform(registrationRequest(email.toUpperCase(), "DONOR"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "email"));
    }

    // ---------- login ----------

    @Test
    void validCredentialsSignInAndGoToDashboard() throws Exception {
        User user = saveUser(Role.DONOR);

        mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password(PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/dashboard"))
                .andExpect(authenticated().withUsername(user.getEmail()).withRoles("DONOR"));
    }

    @Test
    void emailIsMatchedIgnoringCaseAndSpaces() throws Exception {
        User user = saveUser(Role.VOLUNTEER);

        mockMvc.perform(formLogin("/login").userParameter("email")
                        .user("  " + user.getEmail().toUpperCase() + " ").password(PASSWORD))
                .andExpect(authenticated().withUsername(user.getEmail()));
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameGenericFailure() throws Exception {
        User user = saveUser(Role.DONOR);

        mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password("wrong-password-1"))
                .andExpect(redirectedUrl("/login?error"))
                .andExpect(unauthenticated());
        mockMvc.perform(formLogin("/login").userParameter("email").user("nobody@example.test").password(PASSWORD))
                .andExpect(redirectedUrl("/login?error"))
                .andExpect(unauthenticated());
    }

    @Test
    void disabledAccountCannotSignIn() throws Exception {
        User user = saveUser(Role.DONOR);
        user.setEnabled(false);
        users.saveAndFlush(user);

        mockMvc.perform(formLogin("/login").userParameter("email").user(user.getEmail()).password(PASSWORD))
                .andExpect(redirectedUrl("/login?error"))
                .andExpect(unauthenticated());
    }

    @Test
    void loginWithoutCsrfTokenIsForbidden() throws Exception {
        User user = saveUser(Role.DONOR);

        mockMvc.perform(post("/login").param("email", user.getEmail()).param("password", PASSWORD))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginPageShowsGenericErrorMessageOnly() throws Exception {
        mockMvc.perform(get("/login").param("error", ""))
                .andExpect(content().string(containsString("Sign-in failed")));
    }

    // ---------- logout ----------

    @Test
    void logoutEndsTheSessionAndRedirects() throws Exception {
        User user = saveUser(Role.DONOR);
        MvcResult login = mockMvc.perform(formLogin("/login").userParameter("email")
                .user(user.getEmail()).password(PASSWORD)).andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session).isNotNull();

        mockMvc.perform(post("/logout").session(session).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/login?logout"));

        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void logoutByGetRequestDoesNotSignOut() throws Exception {
        User user = saveUser(Role.DONOR);

        mockMvc.perform(get("/logout").with(signedIn(user)))
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl())
                        .isNotEqualTo("/login?logout"));
    }

    @Test
    void logoutWithoutCsrfTokenIsForbidden() throws Exception {
        User user = saveUser(Role.DONOR);

        mockMvc.perform(post("/logout").with(signedIn(user)))
                .andExpect(status().isForbidden());
    }

    // ---------- output escaping ----------

    @Test
    void displayNameIsHtmlEscapedWhereItIsShown() throws Exception {
        User user = new User(uniqueEmail("xss"), passwordEncoder.encode(PASSWORD),
                "<script>alert('x')</script>", Role.DONOR);
        users.saveAndFlush(user);

        mockMvc.perform(get("/donor/home").with(signedIn(user)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("<script>alert"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert")));
    }
}
