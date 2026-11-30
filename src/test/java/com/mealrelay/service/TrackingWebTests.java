package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.TestRoles;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.VolunteerLocationStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** The tracking endpoints and pages: roles, CSRF, input checks, privacy of the answer, and what the pages contain. */
class TrackingWebTests extends NotificationTestBase {

    @Autowired
    private VolunteerLocationStore store;

    private User volunteer;
    private Reserved reserved;
    private Long assignmentId;

    @BeforeEach
    void onTheWay() {
        volunteer = volunteer();
        reserved = reserved();
        assignmentId = accept(volunteer, reserved);
    }

    private void pickUp() {
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), assignmentId));
    }

    private static final String BODY = "{\"latitude\": 17.385, \"longitude\": 78.4867, \"accuracy\": 20}";

    @Test
    void sharingNeedsAVolunteerACsrfTokenAndFoodOnTheWay() throws Exception {
        String url = "/volunteer/assignments/" + assignmentId + "/location";

        // not collected yet
        mockMvc.perform(post(url).with(csrf()).with(signedIn(volunteer)).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value("not-allowed"));

        pickUp();
        mockMvc.perform(post(url).with(signedIn(volunteer)).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden()); // no CSRF token
        mockMvc.perform(post(url).with(csrf()).with(signedIn(saveUser(Role.DONOR))).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(url).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().is3xxRedirection());
        assertThat(store.find(assignmentId)).isEmpty();

        mockMvc.perform(post(url).with(csrf()).with(signedIn(volunteer)).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("stored"));
        mockMvc.perform(post(url).with(csrf()).with(signedIn(volunteer)).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ignored")); // too soon
        assertThat(store.find(assignmentId)).isPresent();
    }

    @Test
    void badPositionsAreAnswered400AndAnotherVolunteerCannotUseThePickup() throws Exception {
        pickUp();
        String url = "/volunteer/assignments/" + assignmentId + "/location";
        for (String body : new String[]{"{\"latitude\": 95, \"longitude\": 78}", "{\"latitude\": 17}", "{}",
                "{\"latitude\": 17, \"longitude\": 78, \"accuracy\": -3}"}) {
            mockMvc.perform(post(url).with(csrf()).with(signedIn(volunteer)).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post(url).with(csrf()).with(signedIn(saveUser(Role.VOLUNTEER))).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isConflict());
        assertThat(store.find(assignmentId)).isEmpty();
    }

    @Test
    void stoppingDeletesThePositionAndNeedsCsrf() throws Exception {
        pickUp();
        store.save(assignmentId, volunteer.getId(), new java.math.BigDecimal("17.385"), new java.math.BigDecimal("78.4867"), null,
                clock.instant(), 5);
        String url = "/volunteer/assignments/" + assignmentId + "/location/stop";
        mockMvc.perform(post(url).with(signedIn(volunteer))).andExpect(status().isForbidden());
        mockMvc.perform(post(url).with(csrf()).with(signedIn(saveUser(Role.VOLUNTEER)))).andExpect(status().isNotFound());
        assertThat(store.find(assignmentId)).isPresent();
        mockMvc.perform(post(url).with(csrf()).with(signedIn(volunteer))).andExpect(status().isOk());
        assertThat(store.find(assignmentId)).isEmpty();
    }

    @Test
    void theRecipientPollsThePositionAndStrangersGetNotFound() throws Exception {
        pickUp();
        store.save(assignmentId, volunteer.getId(), new java.math.BigDecimal("17.385"), new java.math.BigDecimal("78.4867"), 20,
                clock.instant(), 5);
        String url = "/recipient/pickups/" + assignmentId + "/track/position";

        mockMvc.perform(get(url).with(signedIn(reserved.recipient())))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(jsonPath("$.state").value("LIVE"))
                .andExpect(jsonPath("$.latitude").value(17.385))
                .andExpect(jsonPath("$.volunteerName").exists())
                // nothing that identifies or contacts the volunteer beyond the name
                .andExpect(content().string(not(containsString("email"))))
                .andExpect(content().string(not(containsString("phone"))));

        mockMvc.perform(get(url).with(signedIn(saveRecipient(VerificationStatus.VERIFIED)))).andExpect(status().isNotFound());
        mockMvc.perform(get(url).with(signedIn(donor))).andExpect(status().isForbidden());
        mockMvc.perform(get(url).with(signedIn(volunteer))).andExpect(status().isForbidden());
        mockMvc.perform(get(url).with(signedIn(saveUser(Role.ADMIN)))).andExpect(status().isForbidden());
        mockMvc.perform(get(url)).andExpect(status().is3xxRedirection());
    }

    @Test
    void thePagesOfBothSidesShowTheTrackingControls() throws Exception {
        // before the pickup: nothing to share or track
        mockMvc.perform(get("/volunteer/assignments/" + assignmentId).with(signedIn(volunteer)))
                .andExpect(status().isOk()).andExpect(content().string(not(containsString("Share your live location"))));
        mockMvc.perform(get("/recipient/reservations/" + reserved.reservationId()).with(signedIn(reserved.recipient())))
                .andExpect(content().string(not(containsString("Track the volunteer"))));

        pickUp();
        mockMvc.perform(get("/volunteer/assignments/" + assignmentId).with(signedIn(volunteer)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Share your live location")))
                .andExpect(content().string(containsString("data-csrf-token=")))
                .andExpect(content().string(containsString("/js/track-share.js")));
        mockMvc.perform(get("/recipient/reservations/" + reserved.reservationId()).with(signedIn(reserved.recipient())))
                .andExpect(content().string(containsString("Track the volunteer")));
        mockMvc.perform(get("/recipient/pickups/" + assignmentId + "/track").with(signedIn(reserved.recipient())))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("trackMap")))
                .andExpect(content().string(containsString("/js/vendor/leaflet.js")))
                .andExpect(content().string(containsString("estimates, not promises")));
        mockMvc.perform(get("/recipient/pickups/" + assignmentId + "/track").with(signedIn(saveRecipient(VerificationStatus.VERIFIED))))
                .andExpect(status().isNotFound());
    }

    @Test
    void theContentSecurityPolicyAllowsOnlyTheMapTilesAsAnOutsideImageSource() throws Exception {
        pickUp();
        mockMvc.perform(get("/recipient/pickups/" + assignmentId + "/track").with(signedIn(reserved.recipient())))
                .andExpect(header().string("Content-Security-Policy", containsString("img-src 'self' data: https://*.tile.openstreetmap.org")))
                .andExpect(header().string("Content-Security-Policy", containsString("script-src 'self' https://cdn.jsdelivr.net")))
                .andExpect(header().string("Permissions-Policy", containsString("geolocation=(self)")));
    }
}
