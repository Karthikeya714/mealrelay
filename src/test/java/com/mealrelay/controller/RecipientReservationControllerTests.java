package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.DonationReservationRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MvcResult;

/** Reserving and releasing through the real security chain: access, CSRF, messages, who sees the address. */
class RecipientReservationControllerTests extends IntegrationTestBase {

    @Autowired
    private DonationReservationRepository reservations;

    private User donor;

    private FoodDonation available(String title) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle(title);
        donation.setPickupAddressLine("77 Secret Lane");
        return donationRepository.saveAndFlush(donation);
    }

    private String reserveUrl(FoodDonation donation) {
        return "/recipient/donations/" + donation.getId() + "/reserve";
    }

    private Long reservationIdFrom(MvcResult result) {
        String url = result.getResponse().getRedirectedUrl();
        assertThat(url).startsWith("/recipient/reservations/");
        return Long.valueOf(url.substring(url.lastIndexOf('/') + 1));
    }

    // ---------- reserving ----------

    @Test
    void reservingNeedsACsrfToken() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        mockMvc.perform(post(reserveUrl(donation)).with(signedIn(recipient))).andExpect(status().isForbidden());
        assertThat(donationRepository.findById(donation.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    void reservingByGetIsNotAllowed() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get(reserveUrl(available("Stew"))).with(signedIn(recipient)))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void reservingRedirectsToTheReservationWhichShowsTheExactAddress() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        MvcResult result = mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrlPattern("/recipient/reservations/*"))
                .andExpect(flash().attributeExists("success"))
                .andReturn();

        mockMvc.perform(get(result.getResponse().getRedirectedUrl()).with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/reservation-detail"))
                .andExpect(content().string(containsString("77 Secret Lane")))
                .andExpect(content().string(containsString("Release reservation")));
    }

    @Test
    void sendingTheFormTwiceReservesOnceAndBothRequestsLandOnTheSameReservation() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        MvcResult first = mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn();
        MvcResult second = mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn();

        assertThat(second.getResponse().getRedirectedUrl()).isEqualTo(first.getResponse().getRedirectedUrl());
        assertThat(reservations.findByDonationIdOrderByReservedAtAsc(donation.getId())).hasSize(1);
    }

    @Test
    void aSecondOrganizationSeesAClearMessageAndNothingChanges() throws Exception {
        User winner = saveRecipient(VerificationStatus.VERIFIED);
        User late = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(winner))).andExpect(status().is3xxRedirection());

        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(late)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/donations"))
                .andExpect(flash().attribute("error", containsString("has just been reserved by another organization")));
        assertThat(reservations.findByDonationIdOrderByReservedAtAsc(donation.getId())).hasSize(1);
    }

    @Test
    void theDonationsPageShowsThatMessage() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient))
                        .flashAttr("error", "Sorry, this donation has just been reserved by another organization."))
                .andExpect(content().string(containsString("has just been reserved by another organization")));
    }

    @Test
    void aDonationThatHasMovedOnGivesAMessageNotAnErrorPage() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        donation.setStatus(DonationStatus.CANCELLED);
        donationRepository.saveAndFlush(donation);

        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("no longer available")));
    }

    @Test
    void unverifiedRecipientsAreForbiddenAndDraftsAndMissingDonationsAreNotFound() throws Exception {
        FoodDonation donation = available("Stew");
        User pending = saveRecipient(VerificationStatus.PENDING);
        User verified = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation draft = saveDonation(saveUser(Role.DONOR), DonationStatus.DRAFT);

        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(pending))).andExpect(status().isForbidden());
        mockMvc.perform(post(reserveUrl(draft)).with(csrf()).with(signedIn(verified))).andExpect(status().isNotFound());
        mockMvc.perform(post("/recipient/donations/999999999/reserve").with(csrf()).with(signedIn(verified)))
                .andExpect(status().isNotFound());
    }

    @Test
    void onlyRecipientsMayReserve() throws Exception {
        FoodDonation donation = available("Stew");
        for (Role role : new Role[] {Role.DONOR, Role.VOLUNTEER, Role.ADMIN}) {
            mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(saveUser(role))))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(post(reserveUrl(donation)).with(csrf())).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("http://localhost/login"));
    }

    @Test
    void theDetailPageOfADonationOffersAWorkingReserveButton() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        mockMvc.perform(get("/recipient/donations/" + donation.getId()).with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Reserve this donation")))
                .andExpect(content().string(containsString("action=\"/recipient/donations/" + donation.getId() + "/reserve\"")))
                .andExpect(content().string(containsString("data-once")));
    }

    @Test
    void reservedDonationsLeaveTheRecommendationsAndCannotBeOpenedByOthers() throws Exception {
        User winner = saveRecipient(VerificationStatus.VERIFIED);
        User other = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Gone soon");
        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(winner)));

        mockMvc.perform(get("/recipient/donations").with(signedIn(other)))
                .andExpect(content().string(not(containsString("Gone soon"))));
        mockMvc.perform(get("/recipient/donations/" + donation.getId()).with(signedIn(other)))
                .andExpect(status().isNotFound());
    }

    // ---------- viewing and releasing ----------

    @Test
    void reservationPagesAreForTheReservingOrganizationOnly() throws Exception {
        User owner = saveRecipient(VerificationStatus.VERIFIED);
        User stranger = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        MvcResult made = mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(owner))).andReturn();
        String detail = made.getResponse().getRedirectedUrl();

        mockMvc.perform(get(detail).with(signedIn(stranger))).andExpect(status().isForbidden());
        mockMvc.perform(post(detail + "/cancel").with(csrf()).with(signedIn(stranger))).andExpect(status().isForbidden());
        mockMvc.perform(get(detail).with(signedIn(saveUser(Role.DONOR)))).andExpect(status().isForbidden());
        mockMvc.perform(get(detail)).andExpect(status().is3xxRedirection());
        mockMvc.perform(get("/recipient/reservations/999999999").with(signedIn(owner))).andExpect(status().isNotFound());
    }

    @Test
    void theListShowsOnlyMyReservations() throws Exception {
        User mine = saveRecipient(VerificationStatus.VERIFIED);
        User other = saveRecipient(VerificationStatus.VERIFIED);
        mockMvc.perform(post(reserveUrl(available("My stew"))).with(csrf()).with(signedIn(mine)));
        mockMvc.perform(post(reserveUrl(available("Their soup"))).with(csrf()).with(signedIn(other)));

        mockMvc.perform(get("/recipient/reservations").with(signedIn(mine)))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/reservations"))
                .andExpect(content().string(containsString("My stew")))
                .andExpect(content().string(not(containsString("Their soup"))));
    }

    @Test
    void releasingNeedsCsrfThenReturnsTheDonationAndHidesTheAddress() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        MvcResult made = mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn();
        String detail = made.getResponse().getRedirectedUrl();

        mockMvc.perform(post(detail + "/cancel").with(signedIn(recipient))).andExpect(status().isForbidden());
        mockMvc.perform(post(detail + "/cancel").with(csrf()).with(signedIn(recipient)).param("reason", "No transport"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl(detail))
                .andExpect(flash().attributeExists("success"));

        mockMvc.perform(get(detail).with(signedIn(recipient)))
                .andExpect(content().string(containsString("Released")))
                .andExpect(content().string(containsString("No transport")))
                .andExpect(content().string(not(containsString("77 Secret Lane"))))
                .andExpect(content().string(not(containsString("Release reservation"))));
        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(content().string(containsString("Stew")));
    }

    @Test
    void releasingAClosedReservationByAColleagueShowsAMessage() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        Long id = reservationIdFrom(mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn());
        DonationReservation reservation = reservations.findById(id).orElseThrow();
        User colleague = new User(uniqueEmail("colleague"), passwordEncoder.encode(PASSWORD), "Colleague", Role.RECIPIENT);
        colleague.setOrganization(recipient.getOrganization());
        users.saveAndFlush(colleague);
        mockMvc.perform(post("/recipient/reservations/" + id + "/cancel").with(csrf()).with(signedIn(recipient)));

        mockMvc.perform(post("/recipient/reservations/" + id + "/cancel").with(csrf()).with(signedIn(colleague)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("already closed")));
        assertThat(reservation.getId()).isEqualTo(id);
    }

    @Test
    void reasonsAreEscapedWhenDisplayed() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long id = reservationIdFrom(mockMvc.perform(post(reserveUrl(available("Stew"))).with(csrf())
                .with(signedIn(recipient))).andReturn());
        mockMvc.perform(post("/recipient/reservations/" + id + "/cancel").with(csrf()).with(signedIn(recipient))
                .param("reason", "<script>alert(1)</script>"));

        mockMvc.perform(get("/recipient/reservations/" + id).with(signedIn(recipient)))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")));
    }

    @Test
    void theHomePageCountsActiveReservations() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        mockMvc.perform(post(reserveUrl(available("One"))).with(csrf()).with(signedIn(recipient)));
        mockMvc.perform(post(reserveUrl(available("Two"))).with(csrf()).with(signedIn(recipient)));

        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<strong>2</strong> active reservation(s)")));
    }

    // ---------- the donor's side ----------

    @Test
    void theDonorSeesTheReservationHistoryAndCanReleaseWithAReason() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        Long id = reservationIdFrom(mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn());
        String release = "/donor/donations/" + donation.getId() + "/reservations/" + id + "/release";

        mockMvc.perform(get("/donor/donations/" + donation.getId()).with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Release reservation")))
                .andExpect(content().string(containsString(recipient.getOrganization().getName())));

        mockMvc.perform(post(release).with(signedIn(donor))).andExpect(status().isForbidden());
        mockMvc.perform(post(release).with(csrf()).with(signedIn(donor)).param("reason", "  "))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("give a reason")));
        assertThat(reservations.findById(id).orElseThrow().getStatus()).isEqualTo(ReservationStatus.ACTIVE);

        mockMvc.perform(post(release).with(csrf()).with(signedIn(donor)).param("reason", "Food spoiled"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/donor/donations/" + donation.getId()))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/donor/donations/" + donation.getId()).with(signedIn(donor)))
                .andExpect(content().string(containsString("Food spoiled")))
                .andExpect(content().string(containsString("CANCELLED")))
                .andExpect(content().string(not(containsString("Release reservation"))));
    }

    @Test
    void anotherDonorCannotReleaseOrEvenSeeTheReservations() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        Long id = reservationIdFrom(mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient))).andReturn());
        User otherDonor = saveUser(Role.DONOR);

        mockMvc.perform(post("/donor/donations/" + donation.getId() + "/reservations/" + id + "/release")
                        .with(csrf()).with(signedIn(otherDonor)).param("reason", "mine now"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/donor/donations/" + donation.getId()).with(signedIn(otherDonor)))
                .andExpect(status().isForbidden());
        assertThat(reservations.findById(id).orElseThrow().getStatus()).isEqualTo(ReservationStatus.ACTIVE);
    }

    @Test
    void aReservedDonationCannotBeCancelledByTheDonorUntilReleased() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        mockMvc.perform(post(reserveUrl(donation)).with(csrf()).with(signedIn(recipient)));

        mockMvc.perform(post("/donor/donations/" + donation.getId() + "/cancel").with(csrf()).with(signedIn(donor)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("Release the reservation first")));
        List<DonationReservation> history = reservations.findByDonationIdOrderByReservedAtAsc(donation.getId());
        assertThat(history).hasSize(1);
    }
}
