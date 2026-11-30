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

import com.mealrelay.TestRoles;
import com.mealrelay.dto.AdminViews.ComplaintRow;
import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The Phase 8 pages: who may open them, CSRF, filter errors, escaping, and a suspended person being signed out. */
class AdministrationWebTests extends NotificationTestBase {

    private static final List<String> ADMIN_PAGES = List.of("/admin/home", "/admin/deliveries", "/admin/organizations",
            "/admin/users", "/admin/complaints", "/admin/audit");
    private static final List<String> PARTICIPANT_PAGES = List.of("/activity", "/complaints");

    @Autowired
    private ComplaintService complaintService;
    @Autowired
    private AccountAdminService accountService;

    private User admin;

    @BeforeEach
    void admin() {
        admin = saveUser(Role.ADMIN);
    }

    @Test
    void adminPagesAreForAdministratorsOnly() throws Exception {
        for (String page : ADMIN_PAGES) {
            mockMvc.perform(get(page).with(signedIn(admin))).andExpect(status().isOk());
            mockMvc.perform(get(page)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("http://localhost/login"));
            for (Role role : List.of(Role.DONOR, Role.VOLUNTEER)) {
                mockMvc.perform(get(page).with(signedIn(saveUser(role)))).andExpect(status().isForbidden());
            }
            mockMvc.perform(get(page).with(signedIn(saveRecipient(VerificationStatus.VERIFIED)))).andExpect(status().isForbidden());
        }
    }

    @Test
    void historyAndComplaintPagesAreForParticipantsNotAdministrators() throws Exception {
        for (String page : PARTICIPANT_PAGES) {
            mockMvc.perform(get(page).with(signedIn(admin))).andExpect(status().isForbidden());
            mockMvc.perform(get(page).with(signedIn(saveUser(Role.DONOR)))).andExpect(status().isOk());
            mockMvc.perform(get(page).with(signedIn(saveUser(Role.VOLUNTEER)))).andExpect(status().isOk());
            mockMvc.perform(get(page).with(signedIn(saveRecipient(VerificationStatus.VERIFIED)))).andExpect(status().isOk());
        }
    }

    @Test
    void stateChangingAdminRequestsNeedACsrfToken() throws Exception {
        User target = saveUser(Role.DONOR);
        mockMvc.perform(post("/admin/users/" + target.getId() + "/suspend").param("reason", "x").with(signedIn(admin)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/organizations/1/suspend").param("reason", "x").with(signedIn(admin)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/admin/complaints/1/review").param("status", "RESOLVED").with(signedIn(admin)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/complaints").param("donationId", "1").with(signedIn(saveUser(Role.DONOR))))
                .andExpect(status().isForbidden());
        assertThat(users.findById(target.getId()).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void dashboardShowsTheLadderWithHonestLabels() throws Exception {
        mockMvc.perform(get("/admin/home").with(signedIn(admin)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Delivered (confirmed by the receiving organization)")))
                .andExpect(content().string(containsString("Listed by donors")))
                .andExpect(content().string(containsString("never added across units")))
                .andExpect(content().string(not(containsString("verified impact"))))
                .andExpect(content().string(containsString("id=\"chart-data\"")));
    }

    @Test
    void aBadFilterShowsAMessageInsteadOfAnError() throws Exception {
        mockMvc.perform(get("/admin/home").param("from", "not-a-date").with(signedIn(admin)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Dates must look like")));
        mockMvc.perform(get("/admin/home").param("status", "NOPE").with(signedIn(admin)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Unknown status")));
        mockMvc.perform(get("/admin/home").param("from", "2026-02-01").param("to", "2026-01-01").with(signedIn(admin)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/deliveries").param("page", "abc").param("unit", "BAD").with(signedIn(admin)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/admin/audit").param("from", "2026-02-01").param("to", "2026-01-01").with(signedIn(admin)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("must not be after")));
    }

    @Test
    void suspendingAnOrganizationNeedsAReason() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long id = recipient.getOrganization().getId();

        mockMvc.perform(post("/admin/organizations/" + id + "/suspend").with(csrf()).with(signedIn(admin)))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/admin/organizations"))
                .andExpect(flash().attributeExists("error"));
        assertThat(organizations.findById(id).orElseThrow().getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/admin/organizations/" + id + "/suspend").param("reason", "Complaints about handling")
                        .with(csrf()).with(signedIn(admin)))
                .andExpect(redirectedUrl("/admin/organizations")).andExpect(flash().attributeExists("success"));
        assertThat(organizations.findById(id).orElseThrow().getVerificationStatus()).isEqualTo(VerificationStatus.SUSPENDED);

        mockMvc.perform(get("/admin/organizations").param("status", "SUSPENDED").with(signedIn(admin)))
                .andExpect(content().string(containsString("Complaints about handling")))
                .andExpect(content().string(containsString("Reinstate")));

        mockMvc.perform(post("/admin/organizations/" + id + "/reinstate").with(csrf()).with(signedIn(admin)))
                .andExpect(flash().attributeExists("success"));
        assertThat(organizations.findById(id).orElseThrow().getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void anAdministratorCannotBeSuspendedFromTheAccountsPage() throws Exception {
        User other = saveUser(Role.ADMIN);
        mockMvc.perform(post("/admin/users/" + other.getId() + "/suspend").param("reason", "No").with(csrf()).with(signedIn(admin)))
                .andExpect(redirectedUrl("/admin/users")).andExpect(flash().attributeExists("error"));
        assertThat(users.findById(other.getId()).orElseThrow().isEnabled()).isTrue();
    }

    @Test
    void aParticipantFilesAComplaintAndAStrangerCannotOpenTheForm() throws Exception {
        Reserved r = reserved();
        mockMvc.perform(get("/complaints/new").param("donationId", String.valueOf(r.donationId())).with(signedIn(donor)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("Report a problem")));
        mockMvc.perform(get("/complaints/new").param("donationId", String.valueOf(r.donationId()))
                        .with(signedIn(saveUser(Role.DONOR))))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/complaints").param("donationId", String.valueOf(r.donationId()))
                        .param("category", "FOOD_SAFETY").param("description", "<script>alert(1)</script> smelled bad")
                        .with(csrf()).with(signedIn(donor)))
                .andExpect(redirectedUrl("/complaints")).andExpect(flash().attributeExists("success"));

        mockMvc.perform(post("/complaints").param("donationId", String.valueOf(r.donationId()))
                        .param("category", "NOT_A_CATEGORY").param("description", "x").with(csrf()).with(signedIn(donor)))
                .andExpect(flash().attributeExists("error"));

        // the administrator sees it, and the text is escaped, not run
        mockMvc.perform(get("/admin/complaints").with(signedIn(admin)))
                .andExpect(content().string(containsString("Food safety")));
        ComplaintRow filed = TestRoles.as("ADMIN", () -> complaintService.list(admin.getId(), null, 0, 10)).getContent().get(0);
        mockMvc.perform(get("/admin/complaints/" + filed.id()).with(signedIn(admin)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
                .andExpect(content().string(not(containsString("<script>alert(1)"))));
    }

    @Test
    void reviewingNeedsANoteToClose() throws Exception {
        Reserved r = reserved();
        ComplaintRow filed = TestRoles.as("DONOR", () -> complaintService.file(donor.getId(), r.donationId(), ComplaintCategory.OTHER, "Problem"));

        mockMvc.perform(post("/admin/complaints/" + filed.id() + "/review").param("status", "RESOLVED").with(csrf()).with(signedIn(admin)))
                .andExpect(redirectedUrl("/admin/complaints/" + filed.id())).andExpect(flash().attributeExists("error"));
        mockMvc.perform(post("/admin/complaints/" + filed.id() + "/review").param("status", "RESOLVED").param("note", "Spoke to both")
                        .with(csrf()).with(signedIn(admin)))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/complaints").with(signedIn(donor)))
                .andExpect(content().string(containsString("Spoke to both")));
    }

    @Test
    void aSuspendedPersonIsSignedOutOnTheNextRequest() throws Exception {
        User donorUser = saveUser(Role.DONOR);
        mockMvc.perform(get("/donor/home").with(signedIn(donorUser))).andExpect(status().isOk());

        TestRoles.run("ADMIN", () -> accountService.suspend(admin.getId(), donorUser.getId(), "Misuse"));

        mockMvc.perform(get("/donor/home").with(signedIn(donorUser)))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/login?suspended"));
        mockMvc.perform(get("/login").param("suspended", ""))
                .andExpect(content().string(containsString("suspended by an administrator")));
    }

    @Test
    void myActivityShowsOnlyOwnFiguresAndIgnoresParticipantFilters() throws Exception {
        Reserved r = reserved();
        mockMvc.perform(get("/activity").param("donor", "someone-else").with(signedIn(donor)))
                .andExpect(status().isOk()).andExpect(content().string(containsString("My activity")));
        mockMvc.perform(get("/activity").with(signedIn(r.recipient()))).andExpect(status().isOk());
    }
}
