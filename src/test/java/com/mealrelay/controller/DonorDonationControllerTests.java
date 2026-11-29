package com.mealrelay.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.DonationSearchCriteria;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** The donor pages through the real security chain: access, CSRF, validation messages, ownership. */
class DonorDonationControllerTests extends IntegrationTestBase {

    private static final DateTimeFormatter FORM_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    private MockHttpServletRequestBuilder withFormParams(MockHttpServletRequestBuilder request,
                                                         Map<String, String> overrides) {
        LocalDateTime now = LocalDateTime.now(zone()).truncatedTo(ChronoUnit.MINUTES);
        Map<String, String> params = new java.util.HashMap<>(Map.ofEntries(
                Map.entry("title", "Vegetable curry"),
                Map.entry("foodCategory", "COOKED_MEALS"),
                Map.entry("quantity", "12.5"),
                Map.entry("unit", "KILOGRAM"),
                Map.entry("preparedAt", now.minusHours(1).format(FORM_TIME)),
                Map.entry("storageRequirement", "HOT_HELD"),
                Map.entry("handlingNotes", "Kept hot"),
                Map.entry("allergenInfo", "None"),
                Map.entry("pickupAddressLine", "5 Market Road"),
                Map.entry("pickupCity", "Pune"),
                Map.entry("pickupDeadline", now.plusHours(4).format(FORM_TIME))));
        params.putAll(overrides);
        params.forEach(request::param);
        return request;
    }

    private MockHttpServletRequestBuilder createRequest(Map<String, String> overrides) {
        return withFormParams(post("/donor/donations").with(csrf()), overrides);
    }

    // ---------- access ----------

    @Test
    void donorSeesDashboardWithCounts() throws Exception {
        User donor = saveUser(Role.DONOR);
        saveDonation(donor, DonationStatus.AVAILABLE);
        saveDonation(donor, DonationStatus.AVAILABLE);

        mockMvc.perform(get("/donor/home").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(view().name("donor/home"))
                .andExpect(model().attribute("total", 2L))
                .andExpect(content().string(containsString("New donation")));
    }

    @Test
    void nobodyButDonorsReachesTheDonationPages() throws Exception {
        List<String> paths = List.of("/donor/donations", "/donor/donations/new", "/donor/donations/1");
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        for (User user : List.of(recipient, saveUser(Role.VOLUNTEER), saveUser(Role.ADMIN))) {
            for (String path : paths) {
                mockMvc.perform(get(path).with(signedIn(user))).andExpect(status().isForbidden());
            }
            mockMvc.perform(post("/donor/donations").with(signedIn(user)).with(csrf()))
                    .andExpect(status().isForbidden());
        }
        for (String path : paths) {
            mockMvc.perform(get(path))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("http://localhost/login"));
        }
    }

    // ---------- create ----------

    @Test
    void createSavesADraftAndRedirectsToIt() throws Exception {
        User donor = saveUser(Role.DONOR);
        long before = donationRepository.count();

        mockMvc.perform(createRequest(Map.of()).with(signedIn(donor)))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("success"));

        assertThat(donationRepository.count()).isEqualTo(before + 1);
        FoodDonation saved = donationRepository.findAll().stream()
                .filter(d -> d.getDonor().getId().equals(donor.getId())).findFirst().orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(DonationStatus.DRAFT);
    }

    @Test
    void extraRequestParametersCannotSetStatusOwnerOrId() throws Exception {
        User donor = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);

        mockMvc.perform(createRequest(Map.of("status", "AVAILABLE", "donor.id", other.getId().toString(),
                        "id", "1", "version", "99", "rejectionReason", "x")).with(signedIn(donor)))
                .andExpect(status().is3xxRedirection());

        FoodDonation saved = donationRepository.findAll().stream()
                .filter(d -> d.getDonor().getId().equals(donor.getId())).findFirst().orElseThrow();
        assertThat(saved.getStatus()).isEqualTo(DonationStatus.DRAFT);
        assertThat(saved.getDonor().getId()).isEqualTo(donor.getId());
        assertThat(saved.getRejectionReason()).isNull();
        assertThat(saved.getVersion()).isNotEqualTo(99L);
    }

    @Test
    void createWithoutCsrfTokenIsForbidden() throws Exception {
        User donor = saveUser(Role.DONOR);
        long before = donationRepository.count();

        mockMvc.perform(withFormParams(post("/donor/donations"), Map.of()).with(signedIn(donor)))
                .andExpect(status().isForbidden());

        assertThat(donationRepository.count()).isEqualTo(before);
    }

    @Test
    void invalidInputShowsFieldErrorsAndSavesNothing() throws Exception {
        User donor = saveUser(Role.DONOR);
        long before = donationRepository.count();
        String past = LocalDateTime.now(zone()).minusDays(1).format(FORM_TIME);

        mockMvc.perform(createRequest(Map.of("quantity", "0", "pickupDeadline", past, "title", " "))
                        .with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(view().name("donor/donation-form"))
                .andExpect(model().attributeHasFieldErrors("form", "quantity", "pickupDeadline", "title"))
                .andExpect(content().string(containsString("greater than zero")))
                .andExpect(content().string(containsString("must be in the future")));

        assertThat(donationRepository.count()).isEqualTo(before);
    }

    @Test
    void nonNumericQuantityAndBrokenDateGetFriendlyMessages() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(createRequest(Map.of("quantity", "lots", "preparedAt", "yesterday-ish"))
                        .with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "quantity", "preparedAt"))
                .andExpect(content().string(containsString("Please enter a valid number")))
                .andExpect(content().string(containsString("Please enter a valid date and time")));
    }

    @Test
    void unknownCategoryValueIsRejected() throws Exception {
        mockMvc.perform(createRequest(Map.of("foodCategory", "RADIOACTIVE")).with(signedIn(saveUser(Role.DONOR))))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "foodCategory"));
    }

    // ---------- detail, edit, publish, cancel ----------

    @Test
    void donorWalksDraftToPublishedToCancelled() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation draft = saveDonation(donor, DonationStatus.DRAFT);
        String id = draft.getId().toString();

        mockMvc.perform(get("/donor/donations/{id}", id).with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Publish")))
                .andExpect(content().string(containsString("Edit")));

        mockMvc.perform(post("/donor/donations/{id}/publish", id).with(signedIn(donor)).with(csrf()))
                .andExpect(redirectedUrl("/donor/donations/" + id))
                .andExpect(flash().attributeExists("success"));
        assertThat(donationRepository.findById(draft.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.AVAILABLE);

        mockMvc.perform(post("/donor/donations/{id}/cancel", id).with(signedIn(donor)).with(csrf()))
                .andExpect(redirectedUrl("/donor/donations/" + id))
                .andExpect(flash().attributeExists("success"));
        assertThat(donationRepository.findById(draft.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.CANCELLED);
    }

    @Test
    void publishingAnIncompleteDraftShowsWhatIsMissing() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation draft = saveDonation(donor, DonationStatus.DRAFT);
        draft.setHandlingNotes(null);
        donationRepository.saveAndFlush(draft);

        mockMvc.perform(post("/donor/donations/{id}/publish", draft.getId()).with(signedIn(donor)).with(csrf()))
                .andExpect(redirectedUrl("/donor/donations/" + draft.getId()))
                .andExpect(flash().attribute("error", containsString("handling notes")));
        assertThat(donationRepository.findById(draft.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.DRAFT);
    }

    @Test
    void invalidTransitionsShowAnErrorAndChangeNothing() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation reserved = saveDonation(donor, DonationStatus.RESERVED);

        mockMvc.perform(post("/donor/donations/{id}/cancel", reserved.getId()).with(signedIn(donor)).with(csrf()))
                .andExpect(redirectedUrl("/donor/donations/" + reserved.getId()))
                .andExpect(flash().attributeExists("error"));
        mockMvc.perform(post("/donor/donations/{id}/publish", reserved.getId()).with(signedIn(donor)).with(csrf()))
                .andExpect(flash().attributeExists("error"));

        assertThat(donationRepository.findById(reserved.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.RESERVED);
    }

    @Test
    void reservedDonationCannotBeEditedThroughThePages() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation reserved = saveDonation(donor, DonationStatus.RESERVED);
        String originalTitle = reserved.getTitle();

        mockMvc.perform(get("/donor/donations/{id}/edit", reserved.getId()).with(signedIn(donor)))
                .andExpect(redirectedUrl("/donor/donations/" + reserved.getId()))
                .andExpect(flash().attributeExists("error"));
        mockMvc.perform(withFormParams(post("/donor/donations/{id}", reserved.getId()).with(csrf()),
                        Map.of("title", "Sneaky")).with(signedIn(donor)))
                .andExpect(redirectedUrl("/donor/donations/" + reserved.getId()))
                .andExpect(flash().attributeExists("error"));
        mockMvc.perform(get("/donor/donations/{id}", reserved.getId()).with(signedIn(donor)))
                .andExpect(content().string(not(containsString("/edit"))));

        assertThat(donationRepository.findById(reserved.getId()).orElseThrow().getTitle()).isEqualTo(originalTitle);
    }

    @Test
    void editFormIsPrefilledAndSavingUpdatesTheDonation() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation draft = saveDonation(donor, DonationStatus.DRAFT);

        mockMvc.perform(get("/donor/donations/{id}/edit", draft.getId()).with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(view().name("donor/donation-form"))
                .andExpect(content().string(containsString(draft.getTitle())));

        mockMvc.perform(withFormParams(post("/donor/donations/{id}", draft.getId()).with(csrf()),
                        Map.of("title", "Renamed")).with(signedIn(donor)))
                .andExpect(redirectedUrl("/donor/donations/" + draft.getId()));
        assertThat(donationRepository.findById(draft.getId()).orElseThrow().getTitle()).isEqualTo("Renamed");
    }

    @Test
    void invalidEditReShowsTheFormAndKeepsTheOldData() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation draft = saveDonation(donor, DonationStatus.DRAFT);

        mockMvc.perform(withFormParams(post("/donor/donations/{id}", draft.getId()).with(csrf()),
                        Map.of("quantity", "-4")).with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "quantity"));
        assertThat(donationRepository.findById(draft.getId()).orElseThrow().getQuantity()).isEqualByComparingTo("5");
    }

    // ---------- ownership ----------

    @Test
    void anotherDonorGetsForbiddenForEveryActionOnSomeoneElsesDonation() throws Exception {
        User owner = saveUser(Role.DONOR);
        User intruder = saveUser(Role.DONOR);
        FoodDonation donation = saveDonation(owner, DonationStatus.DRAFT);
        Long id = donation.getId();

        mockMvc.perform(get("/donor/donations/{id}", id).with(signedIn(intruder))).andExpect(status().isForbidden());
        mockMvc.perform(get("/donor/donations/{id}/edit", id).with(signedIn(intruder)))
                .andExpect(status().isForbidden());
        mockMvc.perform(withFormParams(post("/donor/donations/{id}", id).with(csrf()), Map.of("title", "Hijacked"))
                        .with(signedIn(intruder)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/donor/donations/{id}/publish", id).with(signedIn(intruder)).with(csrf()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/donor/donations/{id}/cancel", id).with(signedIn(intruder)).with(csrf()))
                .andExpect(status().isForbidden());

        FoodDonation unchanged = donationRepository.findById(id).orElseThrow();
        assertThat(unchanged.getStatus()).isEqualTo(DonationStatus.DRAFT);
        assertThat(unchanged.getTitle()).isEqualTo(donation.getTitle());
    }

    @Test
    void unknownDonationIsNotFound() throws Exception {
        mockMvc.perform(get("/donor/donations/{id}", 999_999_999L).with(signedIn(saveUser(Role.DONOR))))
                .andExpect(status().isNotFound());
    }

    // ---------- list, filters, pagination ----------

    @Test
    void listShowsOnlyOwnDonationsAndAppliesFilters() throws Exception {
        User donor = saveUser(Role.DONOR);
        User other = saveUser(Role.DONOR);
        FoodDonation available = saveDonation(donor, DonationStatus.AVAILABLE);
        FoodDonation cancelled = saveDonation(donor, DonationStatus.CANCELLED);
        FoodDonation foreign = saveDonation(other, DonationStatus.AVAILABLE);

        mockMvc.perform(get("/donor/donations").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString(available.getTitle())))
                .andExpect(content().string(containsString(cancelled.getTitle())))
                .andExpect(content().string(not(containsString(foreign.getTitle()))));

        mockMvc.perform(get("/donor/donations").param("status", "CANCELLED").with(signedIn(donor)))
                .andExpect(content().string(containsString(cancelled.getTitle())))
                .andExpect(content().string(not(containsString(available.getTitle()))));

        mockMvc.perform(get("/donor/donations").param("q", "no-such-title").with(signedIn(donor)))
                .andExpect(content().string(containsString("No donations match")));
    }

    @Test
    void listIsPagedWithLinksThatKeepTheFilters() throws Exception {
        User donor = saveUser(Role.DONOR);
        for (int i = 0; i < 12; i++) {
            saveDonation(donor, DonationStatus.AVAILABLE);
        }

        mockMvc.perform(get("/donor/donations").param("status", "AVAILABLE").param("size", "5")
                        .with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("<span>12</span> donation(s) in total")))
                .andExpect(content().string(containsString("status=AVAILABLE")))
                .andExpect(content().string(containsString("page=2")));
        mockMvc.perform(get("/donor/donations").param("size", "5").param("page", "2").with(signedIn(donor)))
                .andExpect(model().attribute("page", org.hamcrest.Matchers.hasProperty("numberOfElements",
                        org.hamcrest.Matchers.is(2))));
    }

    @Test
    void hugePageSizeAndNegativePageAreCappedNotTrusted() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(get("/donor/donations").param("size", "100000").param("page", "-4").with(signedIn(donor)))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    DonationSearchCriteria used = (DonationSearchCriteria) result.getModelAndView().getModel()
                            .get("criteria");
                    assertThat(used.size()).isEqualTo(DonationSearchCriteria.MAX_SIZE);
                    assertThat(used.page()).isZero();
                });
    }

    @Test
    void unknownStatusOrSortValuesAreBadRequestsNotQueryInput() throws Exception {
        User donor = saveUser(Role.DONOR);

        mockMvc.perform(get("/donor/donations").param("status", "BOGUS").with(signedIn(donor)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/donor/donations").param("sort", "password_hash").with(signedIn(donor)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/donor/donations").param("sort", "TITLE").param("dir", "asc").with(signedIn(donor)))
                .andExpect(status().isOk());
    }

    // ---------- output escaping ----------

    @Test
    void titleIsHtmlEscapedInListDetailAndForm() throws Exception {
        User donor = saveUser(Role.DONOR);
        FoodDonation donation = saveDonation(donor, DonationStatus.DRAFT);
        donation.setTitle("<script>alert('x')</script>");
        donation.setHandlingNotes("<img src=x onerror=alert(1)>");
        donationRepository.saveAndFlush(donation);

        for (String path : List.of("/donor/donations", "/donor/donations/" + donation.getId(),
                "/donor/donations/" + donation.getId() + "/edit")) {
            mockMvc.perform(get(path).with(signedIn(donor)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("<script>alert"))))
                    .andExpect(content().string(not(containsString("<img src=x"))));
        }
    }
}
