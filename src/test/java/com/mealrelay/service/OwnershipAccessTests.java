package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.mealrelay.TestRoles;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.VolunteerLocationStore;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Insecure direct object references: a signed-in person of the right role, but not a party to the donation,
 * reservation or pickup, tries every URL that takes its id. Every request must be refused (403 or 404) and nothing may
 * change. The people who ARE parties (the recipient's colleague, the donor) are checked to still get through.
 */
class OwnershipAccessTests extends NotificationTestBase {

    @Autowired
    private VolunteerLocationStore locations;

    private record Attempt(String label, MockHttpServletRequestBuilder request, boolean mustBeRefused) {
    }

    private static MockHttpServletRequestBuilder withExtras(MockHttpServletRequestBuilder request) {
        return request.param("reason", "I would like to").param("reservationId", "1").param("title", "Hijacked")
                .param("quantity", "1").param("receivedQuantity", "1").param("token", "x");
    }

    @Test
    void peopleWhoAreNotPartiesCannotReadOrChangeAnotherPartysDonationReservationOrPickup() throws Exception {
        User volunteer = volunteer();
        Reserved r = reserved();
        Long assignmentId = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), assignmentId));
        TestRoles.run("VOLUNTEER", () -> trackingService.share(volunteer.getId(), assignmentId, 17.0, 78.0, null));
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), assignmentId, "https://app.test")).link());
        Notification notification = notificationRepository.findByRecipientId(r.recipient().getId(), PageRequest.of(0, 5)).getContent().get(0);

        String d = r.donationId().toString();
        String res = r.reservationId().toString();
        String a = assignmentId.toString();

        List<Attempt> byOtherDonor = new ArrayList<>(List.of(
                new Attempt("donor detail", get("/donor/donations/" + d), true),
                new Attempt("donor edit form", get("/donor/donations/" + d + "/edit"), true),
                new Attempt("donor update", post("/donor/donations/" + d).with(csrf()), true),
                new Attempt("donor publish", post("/donor/donations/" + d + "/publish").with(csrf()), true),
                new Attempt("donor cancel", post("/donor/donations/" + d + "/cancel").with(csrf()), true),
                new Attempt("donor release", post("/donor/donations/" + d + "/reservations/" + res + "/release").with(csrf()), true)));
        List<Attempt> byOtherRecipient = new ArrayList<>(List.of(
                new Attempt("reservation detail", get("/recipient/reservations/" + res), true),
                new Attempt("reservation cancel", post("/recipient/reservations/" + res + "/cancel").with(csrf()), true),
                new Attempt("self-collect", post("/recipient/reservations/" + res + "/self-collect").with(csrf()), true),
                new Attempt("mark picked up", post("/recipient/assignments/" + a + "/picked-up").with(csrf()), true),
                new Attempt("cancel pickup", post("/recipient/assignments/" + a + "/cancel").with(csrf()), true),
                new Attempt("fail pickup", post("/recipient/assignments/" + a + "/fail").with(csrf()), true),
                new Attempt("confirm self delivery", post("/recipient/assignments/" + a + "/delivered").with(csrf()), true),
                new Attempt("track page", get("/recipient/pickups/" + a + "/track"), true),
                new Attempt("track position", get("/recipient/pickups/" + a + "/track/position"), true)));
        List<Attempt> byOtherVolunteer = new ArrayList<>(List.of(
                new Attempt("assignment detail", get("/volunteer/assignments/" + a), true),
                new Attempt("mark picked up", post("/volunteer/assignments/" + a + "/picked-up").with(csrf()), true),
                new Attempt("cancel", post("/volunteer/assignments/" + a + "/cancel").with(csrf()), true),
                new Attempt("fail", post("/volunteer/assignments/" + a + "/fail").with(csrf()), true),
                new Attempt("make QR code", post("/volunteer/assignments/" + a + "/handover-code").with(csrf()), true),
                new Attempt("stop sharing", post("/volunteer/assignments/" + a + "/location/stop").with(csrf()), true)));

        run("another donor", saveUser(Role.DONOR), byOtherDonor);
        run("another recipient organization", saveRecipient(VerificationStatus.VERIFIED), byOtherRecipient);
        run("another volunteer", saveUser(Role.VOLUNTEER), byOtherVolunteer);

        // a code scanned by another organization looks exactly like an invalid code: no title, no volunteer, nothing to confirm
        User outsider = saveRecipient(VerificationStatus.VERIFIED);
        String preview = mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(outsider)).param("code", token)).andReturn().getResponse().getContentAsString();
        String unknown = mockMvc.perform(post("/recipient/handover/preview").with(csrf()).with(signedIn(outsider)).param("code", HandoverTokens.newToken())).andReturn().getResponse().getContentAsString();
        assertThat(preview).doesNotContain(donationRepository.findById(r.donationId()).orElseThrow().getTitle())
                .doesNotContain(volunteer.getDisplayName()).doesNotContain("name=\"receivedQuantity\"");
        assertThat(strip(preview)).as("same answer as for an unknown code").isEqualTo(strip(unknown));
        int confirm = mockMvc.perform(post("/recipient/handover").with(csrf()).with(signedIn(outsider)).param("token", token).param("receivedQuantity", "5"))
                .andReturn().getResponse().getStatus();
        assertThat(confirm).isEqualTo(302);

        // a recipient reading another person's notification or marking it read
        User stranger = saveRecipient(VerificationStatus.VERIFIED);
        int status = mockMvc.perform(post("/notifications/" + notification.getId() + "/read").with(csrf()).with(signedIn(stranger)))
                .andReturn().getResponse().getStatus();
        assertThat(status).as("marking someone else's notification read").isIn(403, 404);
        assertThat(notificationRepository.findById(notification.getId()).orElseThrow().getReadAt()).isNull();

        // nothing changed
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
        var donation = donationRepository.findById(r.donationId()).orElseThrow();
        assertThat(donation.getTitle()).doesNotContain("Hijacked");
        var reservation = reservations.findById(r.reservationId()).orElseThrow();
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        var assignment = assignmentRepository.findById(assignmentId).orElseThrow();
        assertThat(assignment.getStatus()).isEqualTo(AssignmentStatus.PICKED_UP);
        assertThat(assignment.getVolunteer().getId()).isEqualTo(volunteer.getId());
        assertThat(locations.find(assignmentId)).as("the position was not deleted by a stranger").isPresent();

        // the real parties still get through
        User colleague = colleagueOf(r.recipient());
        assertThat(mockMvc.perform(get("/recipient/reservations/" + res).with(signedIn(colleague))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mockMvc.perform(get("/recipient/pickups/" + a + "/track/position").with(signedIn(colleague))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mockMvc.perform(get("/donor/donations/" + d).with(signedIn(donor))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(mockMvc.perform(get("/volunteer/assignments/" + a).with(signedIn(volunteer))).andReturn().getResponse().getStatus()).isEqualTo(200);
        assertThat(BigDecimal.ZERO).isEqualByComparingTo("0"); // keeps the import used if the list above changes
    }

    @Autowired
    private TrackingService trackingService;

    /** The page without the token and the CSRF token, which differ between two requests. */
    private static String strip(String html) {
        return html.replaceAll("[A-Za-z0-9_-]{43}", "T").replaceAll("name=\"_csrf\" value=\"[^\"]*\"", "csrf");
    }

    private void run(String who, User user, List<Attempt> attempts) throws Exception {
        for (Attempt attempt : attempts) {
            int status = mockMvc.perform(withExtras(attempt.request()).with(signedIn(user))).andReturn().getResponse().getStatus();
            assertThat(status).as(who + ": " + attempt.label()).isIn(403, 404);
        }
    }
}
