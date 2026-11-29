package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The donor's "Use my current location": the form, what the server accepts, and the browser permission header. */
class DonorLocationTests extends IntegrationTestBase {

    private static final DateTimeFormatter FORM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private MockHttpServletRequestBuilder createRequest(String... extra) {
        LocalDateTime now = LocalDateTime.now(zone()).truncatedTo(ChronoUnit.MINUTES);
        MockHttpServletRequestBuilder request = post("/donor/donations").with(csrf())
                .param("title", "Vegetable curry").param("foodCategory", "COOKED_MEALS").param("quantity", "12.5")
                .param("unit", "KILOGRAM").param("preparedAt", now.minusHours(1).format(FORM_TIME))
                .param("storageRequirement", "HOT_HELD").param("handlingNotes", "Kept hot").param("allergenInfo", "None")
                .param("pickupAddressLine", "5 Market Road").param("pickupCity", "Pune")
                .param("pickupDeadline", now.plusHours(4).format(FORM_TIME));
        for (int i = 0; i < extra.length; i += 2) {
            request.param(extra[i], extra[i + 1]);
        }
        return request;
    }

    private FoodDonation latestOf(User donor) {
        return donationRepository.findAll().stream().filter(d -> d.getDonor().getId().equals(donor.getId())).findFirst().orElseThrow();
    }

    @Test
    void theFormOffersTheButtonAndExplainsWhatHappens() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(get("/donor/donations/new").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Use my current location")))
                .andExpect(content().string(containsString("Your browser will ask for permission first")))
                .andExpect(content().string(containsString("nothing is")))
                .andExpect(content().string(containsString("id=\"deviceLatitude\"")))
                .andExpect(content().string(containsString("id=\"deviceLongitude\"")))
                .andExpect(content().string(containsString("/js/locate.js")));
        mockMvc.perform(get("/js/locate.js")).andExpect(status().isOk());
    }

    @Test
    void theHiddenFieldsStartEmptyEvenWhenEditingAPositionedDonation() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(createRequest("deviceLatitude", "14.45", "deviceLongitude", "79.98").with(signedIn(donor)))
                .andExpect(status().is3xxRedirection());
        Long id = latestOf(donor).getId();

        String page = mockMvc.perform(get("/donor/donations/{id}/edit", id).with(signedIn(donor)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(page).doesNotContain("14.45").doesNotContain("79.98");
    }

    @Test
    void aPositionPostedByTheFormIsSaved() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(createRequest("deviceLatitude", "14.449372", "deviceLongitude", "79.987376").with(signedIn(donor)))
                .andExpect(status().is3xxRedirection());

        FoodDonation saved = latestOf(donor);
        assertThat(saved.getPickupLatitude()).isEqualByComparingTo("14.449372");
        assertThat(saved.getPickupLongitude()).isEqualByComparingTo("79.987376");
    }

    @Test
    void withoutAPositionTheDonationIsStillSavedFromTheAddress() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(createRequest("deviceLatitude", "", "deviceLongitude", "").with(signedIn(donor)))
                .andExpect(status().is3xxRedirection());

        assertThat(latestOf(donor).getPickupLatitude()).isNull(); // lookups are off in tests
    }

    @Test
    void badPositionsAreShownAsFieldErrorsAndNothingIsSaved() throws Exception {
        User donor = saveUser(Role.DONOR);
        long before = donationRepository.count();

        mockMvc.perform(createRequest("deviceLatitude", "95", "deviceLongitude", "10").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "deviceLatitude"));
        mockMvc.perform(createRequest("deviceLatitude", "abc", "deviceLongitude", "10").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "deviceLatitude"));
        mockMvc.perform(createRequest("deviceLatitude", "14.4").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "deviceLongitude"))
                .andExpect(content().string(containsString("location is incomplete")));

        assertThat(donationRepository.count()).isEqualTo(before);
    }

    @Test
    void thePositionCannotBeSetOnSomeoneElsesDonationOrWithoutCsrf() throws Exception {
        User donor = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);
        mockMvc.perform(createRequest().with(signedIn(donor))).andExpect(status().is3xxRedirection());
        Long id = latestOf(donor).getId();

        mockMvc.perform(post("/donor/donations/{id}", id).with(signedIn(other)).with(csrf())
                .param("deviceLatitude", "1.5").param("deviceLongitude", "2.5")).andExpect(status().isForbidden());
        mockMvc.perform(post("/donor/donations").with(signedIn(donor))
                .param("deviceLatitude", "1.5").param("deviceLongitude", "2.5")).andExpect(status().isForbidden());

        assertThat(donationRepository.findById(id).orElseThrow().getPickupLatitude()).isNull();
    }

    @Test
    void theBrowserIsToldWhichPermissionsThisSiteUses() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(get("/donor/donations/new").with(signedIn(donor)))
                .andExpect(header().string("Permissions-Policy", containsString("geolocation=(self)")))
                .andExpect(header().string("Permissions-Policy", containsString("camera=(self)")))
                .andExpect(header().string("Permissions-Policy", containsString("microphone=()")));
        mockMvc.perform(get("/")).andExpect(header().string("Permissions-Policy", containsString("geolocation=(self)")));
    }
}
