package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.TestRoles;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

class VolunteerControllerTests extends IntegrationTestBase {

    @Autowired
    private ReservationService reservationService;
    @Autowired
    private PickupAssignmentRepository assignments;

    private User donor;
    private User recipient;
    private Long donationId;
    private Long reservationId;

    private void reserve() {
        donor = saveUser(Role.DONOR);
        recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle("Lentil soup");
        donationId = donationRepository.saveAndFlush(donation).getId();
        ReservationView made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        reservationId = made.id();
    }

    /** Accepts through the real endpoint and returns the new assignment's id. */
    private Long accept(User volunteer) throws Exception {
        MvcResult result = mockMvc.perform(post("/volunteer/tasks/{id}/accept", reservationId).with(csrf()).with(signedIn(volunteer)))
                .andExpect(status().is3xxRedirection()).andReturn();
        String url = result.getResponse().getRedirectedUrl();
        return Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
    }

    // ---------- access ----------

    @Test
    void onlyVolunteersCanOpenTheVolunteerPages() throws Exception {
        reserve();
        for (String path : new String[]{"/volunteer/home", "/volunteer/tasks", "/volunteer/assignments"}) {
            mockMvc.perform(get(path).with(signedIn(recipient))).andExpect(status().isForbidden());
            mockMvc.perform(get(path).with(signedIn(donor))).andExpect(status().isForbidden());
            mockMvc.perform(get(path).with(signedIn(saveUser(Role.ADMIN)))).andExpect(status().isForbidden());
            mockMvc.perform(get(path)).andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrlPattern("**/login"));
        }
    }

    @Test
    void everyStateChangingRequestNeedsACsrfTokenAndAPost() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        for (String path : new String[]{"/volunteer/tasks/" + reservationId + "/accept", "/volunteer/assignments/" + id + "/picked-up",
                "/volunteer/assignments/" + id + "/cancel", "/volunteer/assignments/" + id + "/fail",
                "/volunteer/assignments/" + id + "/handover-code"}) {
            mockMvc.perform(post(path).with(signedIn(volunteer))).andExpect(status().isForbidden());
            mockMvc.perform(get(path).with(signedIn(volunteer))).andExpect(status().isMethodNotAllowed());
        }
        assertThat(assignments.findById(id).orElseThrow().getStatus().name()).isEqualTo("ASSIGNED");
    }

    // ---------- the board ----------

    @Test
    void theBoardShowsPickupsWithCitiesButNoAddresses() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);

        mockMvc.perform(get("/volunteer/tasks").with(signedIn(volunteer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lentil soup")))
                .andExpect(content().string(containsString("Accept this pickup")))
                .andExpect(content().string(not(containsString("1 Test Street"))))
                .andExpect(content().string(not(containsString("1 Main Street"))));
        mockMvc.perform(get("/volunteer/home").with(signedIn(volunteer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lentil soup")))
                .andExpect(content().string(containsString("Active pickups")));
    }

    // ---------- accepting and the steps ----------

    @Test
    void acceptingShowsTheAddressesOnTheNewAssignmentPage() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("1 Test Street")))
                .andExpect(content().string(containsString("1 Main Street")))
                .andExpect(content().string(containsString("I have picked up the food")))
                .andExpect(content().string(containsString("Cancel pickup")))
                .andExpect(content().string(not(containsString("Make a delivery code"))));
        mockMvc.perform(get("/volunteer/assignments").with(signedIn(volunteer)))
                .andExpect(content().string(containsString("Lentil soup")));
    }

    @Test
    void aSecondVolunteerIsSentBackToTheBoardWithAMessage() throws Exception {
        reserve();
        accept(saveUser(Role.VOLUNTEER));
        User late = saveUser(Role.VOLUNTEER);

        mockMvc.perform(post("/volunteer/tasks/{id}/accept", reservationId).with(csrf()).with(signedIn(late)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/volunteer/tasks"))
                .andExpect(flash().attribute("error", containsString("taken")));
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(reservationId)).hasSize(1);
    }

    @Test
    void acceptingAnUnknownPickupIsA404() throws Exception {
        reserve();

        mockMvc.perform(post("/volunteer/tasks/{id}/accept", 999_999_999L).with(csrf()).with(signedIn(saveUser(Role.VOLUNTEER))))
                .andExpect(status().isNotFound());
    }

    @Test
    void otherVolunteersCannotOpenSomeoneElsesAssignment() throws Exception {
        reserve();
        Long id = accept(saveUser(Role.VOLUNTEER));
        User other = saveUser(Role.VOLUNTEER);

        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(other))).andExpect(status().isForbidden());
        mockMvc.perform(post("/volunteer/assignments/{id}/picked-up", id).with(csrf()).with(signedIn(other)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/volunteer/assignments/{id}/handover-code", id).with(csrf()).with(signedIn(other)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/volunteer/assignments/{id}", 999_999_999L).with(signedIn(other))).andExpect(status().isNotFound());
    }

    @Test
    void pickingUpThenMakingACodeShowsAQrImageOnce() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        mockMvc.perform(post("/volunteer/assignments/{id}/picked-up", id).with(csrf()).with(signedIn(volunteer)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/volunteer/assignments/" + id))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(content().string(containsString("Make a delivery code")))
                .andExpect(content().string(not(containsString("I have picked up the food"))))
                .andExpect(content().string(not(containsString("Cancel pickup"))));

        MvcResult made = mockMvc.perform(post("/volunteer/assignments/{id}/handover-code", id).with(csrf()).with(signedIn(volunteer)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("handoverCode"))
                .andReturn();
        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)).flashAttrs(made.getFlashMap()))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("data:image/png;base64,")))
                .andExpect(content().string(containsString("/recipient/handover#")))
                .andExpect(content().string(containsString("works once")));
        // reloading the page does not show the code again
        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(content().string(not(containsString("data:image/png;base64,"))));
    }

    @Test
    void aCodeWithALocalhostLinkWarnsThatPhonesCannotOpenIt() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);
        mockMvc.perform(post("/volunteer/assignments/{id}/picked-up", id).with(csrf()).with(signedIn(volunteer)));
        MvcResult made = mockMvc.perform(post("/volunteer/assignments/{id}/handover-code", id).with(csrf()).with(signedIn(volunteer)))
                .andReturn();

        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)).flashAttrs(made.getFlashMap()))
                .andExpect(content().string(containsString("points to <strong>localhost</strong>")))
                .andExpect(content().string(containsString("Scan delivery code")));
    }

    @Test
    void aCodeCannotBeMadeBeforeThePickup() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        mockMvc.perform(post("/volunteer/assignments/{id}/handover-code", id).with(csrf()).with(signedIn(volunteer)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("picked up")))
                .andExpect(flash().attributeCount(1));
    }

    @Test
    void cancellingSendsTheVolunteerToTheListAndFreesThePickup() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        mockMvc.perform(post("/volunteer/assignments/{id}/cancel", id).with(csrf()).with(signedIn(volunteer))
                        .param("reason", "Car trouble"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/volunteer/assignments"))
                .andExpect(flash().attribute("success", containsString("back on the board")));
        mockMvc.perform(get("/volunteer/tasks").with(signedIn(saveUser(Role.VOLUNTEER))))
                .andExpect(content().string(containsString("Lentil soup")));
        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(content().string(containsString("Car trouble")))
                .andExpect(content().string(not(containsString("1 Test Street"))));
    }

    @Test
    void failingNeedsAReasonAndShowsItAfterwards() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);

        mockMvc.perform(post("/volunteer/assignments/{id}/fail", id).with(csrf()).with(signedIn(volunteer)).param("reason", " "))
                .andExpect(flash().attribute("error", containsString("reason")));
        mockMvc.perform(post("/volunteer/assignments/{id}/fail", id).with(csrf()).with(signedIn(volunteer))
                        .param("reason", "Nobody answered the door"))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(content().string(containsString("Nobody answered the door")));
    }

    @Test
    void reasonsAreEscapedWhereverTheyAreShown() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer);
        mockMvc.perform(post("/volunteer/assignments/{id}/cancel", id).with(csrf()).with(signedIn(volunteer))
                .param("reason", "<script>alert(1)</script>"));

        mockMvc.perform(get("/volunteer/assignments/{id}", id).with(signedIn(volunteer)))
                .andExpect(content().string(not(containsString("<script>alert(1)"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)")));
    }

    @Test
    void theSecurityPolicyAllowsTheInlineQrImage() throws Exception {
        reserve();
        User volunteer = saveUser(Role.VOLUNTEER);

        mockMvc.perform(get("/volunteer/tasks").with(signedIn(volunteer)))
                .andExpect(header().string("Content-Security-Policy", containsString("img-src 'self' data:")))
                .andExpect(header().string("Referrer-Policy", "same-origin"));
    }
}
