package com.mealrelay.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Which role may reach which URL, and what anonymous visitors see. */
class AccessControlTests extends IntegrationTestBase {

    private static final Map<String, Role> ROLE_ONLY_PAGES = Map.of(
            "/donor/home", Role.DONOR,
            "/recipient/home", Role.RECIPIENT,
            "/volunteer/home", Role.VOLUNTEER,
            "/admin/home", Role.ADMIN,
            "/admin/organizations", Role.ADMIN);

    private User userWithRole(Role role) {
        return role == Role.RECIPIENT ? saveRecipient(VerificationStatus.PENDING) : saveUser(role);
    }

    @Test
    void publicPagesAreOpenToAnonymousVisitors() throws Exception {
        for (String path : List.of("/", "/login", "/register", "/health", "/css/mealrelay.css")) {
            mockMvc.perform(get(path)).andExpect(status().isOk());
        }
    }

    @Test
    void anonymousVisitorsAreSentToLoginForEveryProtectedPage() throws Exception {
        for (String path : List.of("/dashboard", "/donor/home", "/recipient/home", "/volunteer/home",
                "/admin/home", "/admin/organizations", "/anything-else")) {
            mockMvc.perform(get(path))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("http://localhost/login"));
        }
    }

    @Test
    void everyRoleReachesOnlyItsOwnPages() throws Exception {
        for (Role role : Role.values()) {
            User user = userWithRole(role);
            for (Map.Entry<String, Role> page : ROLE_ONLY_PAGES.entrySet()) {
                int expected = page.getValue() == role ? 200 : 403;
                mockMvc.perform(get(page.getKey()).with(signedIn(user)))
                        .andExpect(result -> assertThat(result.getResponse().getStatus())
                                .as(role + " requesting " + page.getKey())
                                .isEqualTo(expected));
            }
        }
    }

    @Test
    void dashboardSendsEachRoleToItsOwnHome() throws Exception {
        Map<Role, String> homes = Map.of(
                Role.DONOR, "/donor/home",
                Role.RECIPIENT, "/recipient/home",
                Role.VOLUNTEER, "/volunteer/home",
                Role.ADMIN, "/admin/home");
        for (Map.Entry<Role, String> home : homes.entrySet()) {
            mockMvc.perform(get("/dashboard").with(signedIn(userWithRole(home.getKey()))))
                    .andExpect(redirectedUrl(home.getValue()));
        }
    }

    @Test
    void navigationShowsOnlyLinksForTheSignedInRole() throws Exception {
        mockMvc.perform(get("/donor/home").with(signedIn(saveUser(Role.DONOR))))
                .andExpect(content().string(containsString("Donor home")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Verify organizations"))))
                .andExpect(content().string(containsString("Sign out")));
        mockMvc.perform(get("/admin/home").with(signedIn(saveUser(Role.ADMIN))))
                .andExpect(content().string(containsString("Verify organizations")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Donor home"))));
        mockMvc.perform(get("/"))
                .andExpect(content().string(containsString("Sign in")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Sign out"))));
    }

    @Test
    void accessDeniedPageDoesNotExposeInternalDetails() throws Exception {
        mockMvc.perform(get("/admin/home").with(signedIn(saveUser(Role.DONOR))))
                .andExpect(status().isForbidden());
    }

    // ---------- admin verification endpoints ----------

    @Test
    void nonAdminsCannotVerifyOrRejectOrganizations() throws Exception {
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);
        for (Role role : List.of(Role.DONOR, Role.RECIPIENT, Role.VOLUNTEER)) {
            User user = userWithRole(role);
            mockMvc.perform(post("/admin/organizations/{id}/verify", org.getId()).with(signedIn(user)).with(csrf()))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/admin/organizations/{id}/reject", org.getId()).with(signedIn(user)).with(csrf()))
                    .andExpect(status().isForbidden());
        }
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    void anonymousCannotVerifyOrganizations() throws Exception {
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        mockMvc.perform(post("/admin/organizations/{id}/verify", org.getId()).with(csrf()))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    void adminDecisionWithoutCsrfTokenIsForbidden() throws Exception {
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        mockMvc.perform(post("/admin/organizations/{id}/verify", org.getId()).with(signedIn(saveUser(Role.ADMIN))))
                .andExpect(status().isForbidden());
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    void adminCanVerifyAndTheRecipientThenSeesVerifiedStatus() throws Exception {
        User admin = saveUser(Role.ADMIN);
        User recipient = saveRecipient(VerificationStatus.PENDING);
        Long orgId = recipient.getOrganization().getId();

        mockMvc.perform(get("/admin/organizations").with(signedIn(admin)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(recipient.getEmail())));

        mockMvc.perform(post("/admin/organizations/{id}/verify", orgId).with(signedIn(admin)).with(csrf()))
                .andExpect(redirectedUrl("/admin/organizations"));

        assertThat(organizations.findById(orgId).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.VERIFIED);
        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(content().string(containsString("verified")));
    }

    @Test
    void pendingRecipientSeesThatTheyCannotAcceptDonationsYet() throws Exception {
        mockMvc.perform(get("/recipient/home").with(signedIn(saveRecipient(VerificationStatus.PENDING))))
                .andExpect(content().string(containsString("awaiting verification")))
                .andExpect(content().string(containsString("cannot accept donations")));
    }

    @Test
    void decidingTwiceShowsAnErrorInsteadOfChangingTheDecision() throws Exception {
        User admin = saveUser(Role.ADMIN);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);
        mockMvc.perform(post("/admin/organizations/{id}/verify", org.getId()).with(signedIn(admin)).with(csrf()));

        mockMvc.perform(post("/admin/organizations/{id}/reject", org.getId()).with(signedIn(admin)).with(csrf()))
                .andExpect(redirectedUrl("/admin/organizations"))
                .andExpect(flash().attributeExists("error"));
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void verifyingAnUnknownOrganizationIsNotFound() throws Exception {
        mockMvc.perform(post("/admin/organizations/{id}/verify", 999_999_999L)
                        .with(signedIn(saveUser(Role.ADMIN))).with(csrf()))
                .andExpect(status().isNotFound());
    }
}
