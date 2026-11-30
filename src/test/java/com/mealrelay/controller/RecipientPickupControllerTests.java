package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.TestRoles;
import com.mealrelay.dto.HandoverCode;
import com.mealrelay.dto.PickupView;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.service.HandoverTokens;
import com.mealrelay.service.PickupService;
import com.mealrelay.service.ReservationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RecipientPickupControllerTests extends IntegrationTestBase {

    @Autowired
    private ReservationService reservationService;
    @Autowired
    private PickupService pickupService;
    @Autowired
    private DonationReservationRepository reservations;

    private User donor;
    private User recipient;
    private User volunteer;
    private Long donationId;
    private Long reservationId;

    private void reserve() {
        donor = saveUser(Role.DONOR);
        recipient = saveRecipient(VerificationStatus.VERIFIED);
        volunteer = saveUser(Role.VOLUNTEER);
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle("Lentil soup");
        donationId = donationRepository.saveAndFlush(donation).getId();
        ReservationView made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        reservationId = made.id();
    }

    private PickupView accepted() {
        return TestRoles.as("VOLUNTEER", () -> pickupService.accept(volunteer.getId(), reservationId));
    }

    /** A volunteer delivery on its way, with a fresh code. Returns the token. */
    private String onTheWayWithCode() {
        PickupView view = accepted();
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), view.id()));
        HandoverCode code = TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), view.id(), "https://app.test"));
        return HandoverTokens.extract(code.link());
    }

    private DonationStatus donationStatus() {
        donationRepository.flush();
        return donationRepository.findById(donationId).orElseThrow().getStatus();
    }

    // ---------- the reservation page ----------

    @Test
    void theReservationPageOffersVolunteersAndSelfCollection() throws Exception {
        reserve();

        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Pickup and delivery")))
                .andExpect(content().string(containsString("A volunteer can accept this pickup")))
                .andExpect(content().string(containsString("We will collect it ourselves")));
    }

    @Test
    void selfCollectionIsRecordedAndNoLongerOffered() throws Exception {
        reserve();

        mockMvc.perform(post("/recipient/reservations/{id}/self-collect", reservationId).with(csrf()).with(signedIn(recipient)))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/reservations/" + reservationId))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(containsString("collects it")))
                .andExpect(content().string(containsString("We have picked it up")))
                .andExpect(content().string(not(containsString("We will collect it ourselves"))));
    }

    @Test
    void theRecipientSeesWhichVolunteerAcceptedAndCanRemoveThemWithAReason() throws Exception {
        reserve();
        PickupView view = accepted();

        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(containsString(volunteer.getDisplayName())))
                .andExpect(content().string(containsString("Cancel pickup")))
                .andExpect(content().string(not(containsString("We will collect it ourselves"))));
        mockMvc.perform(post("/recipient/assignments/{id}/cancel", view.id()).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()).param("reason", ""))
                .andExpect(flash().attribute("error", containsString("reason")));
        mockMvc.perform(post("/recipient/assignments/{id}/cancel", view.id()).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()).param("reason", "Volunteer cannot be reached"))
                .andExpect(flash().attribute("success", containsString("back on the volunteers' board")));
    }

    @Test
    void otherOrganizationsCannotSeeOrActOnThePickup() throws Exception {
        reserve();
        PickupView view = accepted();
        User other = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(other))).andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/reservations/{id}/self-collect", reservationId).with(csrf()).with(signedIn(other)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/assignments/{id}/cancel", view.id()).with(csrf()).with(signedIn(other))
                .param("reservationId", reservationId.toString()).param("reason", "x")).andExpect(status().isForbidden());
    }

    @Test
    void recipientEndpointsNeedCsrfAndTheRecipientRole() throws Exception {
        reserve();
        PickupView view = accepted();

        mockMvc.perform(post("/recipient/reservations/{id}/self-collect", reservationId).with(signedIn(recipient)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/handover").with(signedIn(recipient)).param("token", "x"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(volunteer)).param("code", HandoverTokens.newToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(volunteer)).param("token", "x"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/assignments/{id}/delivered", view.id()).with(csrf()).with(signedIn(donor))
                .param("reservationId", reservationId.toString())).andExpect(status().isForbidden());
    }

    // ---------- scanning the code ----------

    @Test
    void scanningAValidCodeShowsTheHandoverForm() throws Exception {
        reserve();
        String token = onTheWayWithCode();

        mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(recipient)).param("code", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Lentil soup")))
                .andExpect(content().string(containsString(volunteer.getDisplayName())))
                .andExpect(content().string(containsString("name=\"receivedQuantity\"")))
                .andExpect(content().string(containsString("Confirm that we received the food")));
        assertThat(donationStatus()).as("viewing changes nothing").isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void anotherOrganizationAndGarbageGetANeutralMessageNotAnError() throws Exception {
        reserve();
        String token = onTheWayWithCode();
        User other = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(other)).param("code", token))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("not valid for your organization")))
                .andExpect(content().string(not(containsString("Lentil soup"))));
        mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(recipient)).param("code", "x".repeat(43)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("not valid")));
        for (String bad : new String[]{"nonsense", "<img src=x onerror=alert(1)>"}) {
            mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(recipient)).param("code", bad))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("does not look like")))
                    .andExpect(content().string(not(containsString("<img src=x"))));
        }
        // an encoded slash never reaches the application: the firewall refuses it
        int firewalled = mockMvc.perform(get("/recipient/handover/..%2F..%2Fadmin").with(signedIn(recipient)))
                .andReturn().getResponse().getStatus();
        assertThat(firewalled).isBetween(400, 499);
    }

    @Test
    void anonymousVisitorsAreAskedToSignInFirst() throws Exception {
        mockMvc.perform(get("/recipient/handover"))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern("**/login"));
    }

    @Test
    void confirmingTheHandoverCompletesTheDonation() throws Exception {
        reserve();
        String token = onTheWayWithCode();

        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                        .param("token", token).param("receivedQuantity", "4.5").param("notes", "Fresh"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/reservations/" + reservationId))
                .andExpect(flash().attribute("success", containsString("Handover confirmed")));

        assertThat(donationStatus()).isEqualTo(DonationStatus.COMPLETED);
        assertThat(reservations.findById(reservationId).orElseThrow().getStatus()).isEqualTo(ReservationStatus.FULFILLED);
        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(containsString("Delivered")))
                .andExpect(content().string(containsString("received")))
                .andExpect(content().string(containsString(">4.5</span>")));
    }

    @Test
    void theSameCodeCannotBeUsedAgain() throws Exception {
        reserve();
        String token = onTheWayWithCode();
        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                .param("token", token).param("receivedQuantity", "5"));

        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                        .param("token", token).param("receivedQuantity", "5"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/handover"))
                .andExpect(flash().attribute("error", containsString("already used")));
    }

    @Test
    void aBadQuantityKeepsTheCodeUsableAndExplainsWhy() throws Exception {
        reserve();
        String token = onTheWayWithCode();

        for (String bad : new String[]{"", "abc", "0", "-2", "999"}) {
            mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                            .param("token", token).param("receivedQuantity", bad))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/recipient/handover"))
                    .andExpect(flash().attributeExists("error"));
        }
        assertThat(donationStatus()).isEqualTo(DonationStatus.PICKED_UP);
        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                        .param("token", token).param("receivedQuantity", "5"))
                .andExpect(flash().attribute("success", containsString("Handover confirmed")));
    }

    @Test
    void aMalformedTokenInThePostIsNeverEchoedBackIntoTheAddress() throws Exception {
        reserve();

        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(recipient))
                        .param("token", "\"><script>alert(1)</script>").param("receivedQuantity", "1"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/handover"))
                .andExpect(flash().attributeExists("error"));
    }

    @Test
    void anotherOrganizationCannotConfirmWithSomeoneElsesCode() throws Exception {
        reserve();
        String token = onTheWayWithCode();
        User other = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(other))
                        .param("token", token).param("receivedQuantity", "5"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attribute("error", containsString("not valid for your organization")));
        assertThat(donationStatus()).isEqualTo(DonationStatus.PICKED_UP);
    }

    // ---------- the in-app scanner ----------

    @Test
    void theScannerPageHasTheCameraAndAPasteFallback() throws Exception {
        reserve();

        mockMvc.perform(get("/recipient/scan").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<video")))
                .andExpect(content().string(containsString("Start the camera")))
                .andExpect(content().string(containsString("/js/vendor/jsQR.js")))
                .andExpect(content().string(containsString("/js/scan.js")))
                .andExpect(content().string(containsString("name=\"code\"")))
                .andExpect(content().string(containsString("name=\"_csrf\"")));
    }

    @Test
    void theScannerAndItsScriptsAreServedAndOnlyForRecipients() throws Exception {
        reserve();

        mockMvc.perform(get("/js/scan.js")).andExpect(status().isOk());
        mockMvc.perform(get("/js/vendor/jsQR.js")).andExpect(status().isOk());
        mockMvc.perform(get("/recipient/scan").with(signedIn(volunteer))).andExpect(status().isForbidden());
        mockMvc.perform(get("/recipient/scan").with(signedIn(donor))).andExpect(status().isForbidden());
        mockMvc.perform(get("/recipient/scan"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrlPattern("**/login"));
    }

    @Test
    void aScannedLinkShowsTheHandoverPageWithoutPuttingTheTokenInAnAddress() throws Exception {
        reserve();
        String token = onTheWayWithCode();

        for (String scanned : new String[]{token, "https://app.test/recipient/handover#" + token,
                "https://app.test/recipient/handover/" + token, "http://172.16.32.31:8080/recipient/handover#" + token}) {
            mockMvc.perform(post("/recipient/scan").with(csrf()).with(signedIn(recipient)).param("code", scanned))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(content().string(containsString("Lentil soup")));
        }
    }

    @Test
    void theQrLinkHoldsTheTokenAfterAHashAndTheLandingPageReadsItWithAScript() throws Exception {
        reserve();
        PickupView view = accepted();
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), view.id()));
        HandoverCode code = TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), view.id(), "https://app.test"));

        assertThat(code.link()).startsWith("https://app.test/recipient/handover#").doesNotContain("/recipient/handover/");
        mockMvc.perform(get("/recipient/handover").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"autoForm\"")))
                .andExpect(content().string(containsString("/js/handover-open.js")));
        mockMvc.perform(get("/recipient/handover").with(signedIn(volunteer))).andExpect(status().isForbidden());
    }

    @Test
    void theOldAddressWithTheTokenInThePathIsGone() throws Exception {
        reserve();
        String token = onTheWayWithCode();

        int status = mockMvc.perform(get("/recipient/handover/" + token).with(signedIn(recipient))).andReturn().getResponse().getStatus();

        assertThat(status).isBetween(400, 499);
    }

    @Test
    void somethingThatIsNotADeliveryCodeSendsTheRecipientBackWithAMessage() throws Exception {
        reserve();

        for (String junk : new String[]{"", "hello", "https://example.com/", "<script>alert(1)</script>"}) {
            mockMvc.perform(post("/recipient/scan").with(csrf()).with(signedIn(recipient)).param("code", junk))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("/recipient/scan"))
                    .andExpect(flash().attribute("error", containsString("does not look like a MealRelay delivery code")));
        }
        mockMvc.perform(post("/recipient/scan").with(csrf()).with(signedIn(recipient)))
                .andExpect(redirectedUrl("/recipient/scan"));
    }

    @Test
    void scanningNeedsCsrfAndTheRecipientRole() throws Exception {
        reserve();
        String token = HandoverTokens.newToken();

        mockMvc.perform(post("/recipient/scan").with(signedIn(recipient)).param("code", token))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/recipient/scan").with(csrf()).with(signedIn(volunteer)).param("code", token))
                .andExpect(status().isForbidden());
    }

    @Test
    void theReservationPagePointsToTheScannerOnceTheFoodIsOnItsWay() throws Exception {
        reserve();
        PickupView view = accepted();
        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(not(containsString("scan the QR code on their screen"))));

        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), view.id()));

        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(containsString("scan the QR code on their screen")))
                .andExpect(content().string(containsString("/recipient/scan")));
    }

    @Test
    void theNavigationOffersTheScannerToRecipients() throws Exception {
        reserve();

        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(content().string(containsString("Scan delivery code")));
        mockMvc.perform(get("/volunteer/home").with(signedIn(volunteer)))
                .andExpect(content().string(not(containsString("Scan delivery code"))));
    }

    // ---------- self collection to the end ----------

    @Test
    void aRecipientThatCollectsItselfConfirmsDeliveryOnItsOwnPage() throws Exception {
        reserve();
        mockMvc.perform(post("/recipient/reservations/{id}/self-collect", reservationId).with(csrf()).with(signedIn(recipient)));
        Long assignmentId = firstAssignmentId();

        mockMvc.perform(post("/recipient/assignments/{id}/picked-up", assignmentId).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()))
                .andExpect(flash().attributeExists("success"));
        mockMvc.perform(get("/recipient/reservations/{id}", reservationId).with(signedIn(recipient)))
                .andExpect(content().string(containsString("Confirm delivery")))
                .andExpect(content().string(containsString("Quantity received")));
        mockMvc.perform(post("/recipient/assignments/{id}/delivered", assignmentId).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()).param("receivedQuantity", "5"))
                .andExpect(flash().attribute("success", containsString("Delivery confirmed")));

        assertThat(donationStatus()).isEqualTo(DonationStatus.COMPLETED);
    }

    @Test
    void failingNeedsAReasonOnTheRecipientSideToo() throws Exception {
        reserve();
        mockMvc.perform(post("/recipient/reservations/{id}/self-collect", reservationId).with(csrf()).with(signedIn(recipient)));
        Long assignmentId = firstAssignmentId();

        mockMvc.perform(post("/recipient/assignments/{id}/fail", assignmentId).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()).param("reason", ""))
                .andExpect(flash().attribute("error", containsString("reason")));
        mockMvc.perform(post("/recipient/assignments/{id}/fail", assignmentId).with(csrf()).with(signedIn(recipient))
                        .param("reservationId", reservationId.toString()).param("reason", "Vehicle problem"))
                .andExpect(flash().attributeExists("success"));
    }

    // ---------- the donor's view ----------

    @Test
    void theDonorSeesPickupProgressOnTheDonationPage() throws Exception {
        reserve();
        PickupView view = accepted();
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), view.id()));

        mockMvc.perform(get("/donor/donations/{id}", donationId).with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Pickup and delivery")))
                .andExpect(content().string(containsString(volunteer.getDisplayName())))
                .andExpect(content().string(containsString("On the way")))
                .andExpect(content().string(containsString("Picked up")));
    }

    @Test
    void aDonorWithNoPickupYetIsToldSo() throws Exception {
        reserve();

        mockMvc.perform(get("/donor/donations/{id}", donationId).with(signedIn(donor)))
                .andExpect(content().string(containsString("No pickup has been arranged yet")));
    }

    @Test
    void releasingTheReservationFromTheRecipientPageCancelsAnUncollectedPickup() throws Exception {
        reserve();
        PickupView view = accepted();

        mockMvc.perform(post("/recipient/reservations/{id}/cancel", reservationId).with(csrf()).with(signedIn(recipient))
                        .param("reason", "Plans changed"))
                .andExpect(flash().attribute("success", containsString("Reservation released")));

        assertThat(donationStatus()).isEqualTo(DonationStatus.AVAILABLE);
        mockMvc.perform(get("/volunteer/assignments/{id}", view.id()).with(signedIn(volunteer)))
                .andExpect(content().string(containsString("The reservation was released")));
    }

    @Test
    void aReservationCannotBeReleasedOnceTheFoodIsOnTheRoad() throws Exception {
        reserve();
        onTheWayWithCode();

        mockMvc.perform(post("/recipient/reservations/{id}/cancel", reservationId).with(csrf()).with(signedIn(recipient)))
                .andExpect(flash().attribute("error", containsString("already been picked up")));
        assertThat(donationStatus()).isEqualTo(DonationStatus.PICKED_UP);
    }

    private Long firstAssignmentId() {
        return TestRoles.as("RECIPIENT", () -> pickupService.forReservation(recipient.getId(), reservationId)).get(0).id();
    }
}
