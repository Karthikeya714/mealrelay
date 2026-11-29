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
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import org.junit.jupiter.api.Test;

/** The recipient pages through the real security chain: access, what is shown, what is hidden, the profile form. */
class RecipientDiscoveryControllerTests extends IntegrationTestBase {

    private FoodDonation availableDonation(String title) {
        FoodDonation donation = saveDonation(saveUser(Role.DONOR), DonationStatus.AVAILABLE);
        donation.setTitle(title);
        return donationRepository.saveAndFlush(donation);
    }

    // ---------- access ----------

    @Test
    void anonymousVisitorsAreSentToLogin() throws Exception {
        for (String path : new String[] {"/recipient/home", "/recipient/donations", "/recipient/donations/1", "/recipient/profile"}) {
            mockMvc.perform(get(path)).andExpect(status().is3xxRedirection())
                    .andExpect(redirectedUrl("http://localhost/login"));
        }
    }

    @Test
    void otherRolesAreForbidden() throws Exception {
        for (Role role : new Role[] {Role.DONOR, Role.VOLUNTEER, Role.ADMIN}) {
            User user = saveUser(role);
            for (String path : new String[] {"/recipient/home", "/recipient/donations", "/recipient/donations/1", "/recipient/profile"}) {
                mockMvc.perform(get(path).with(signedIn(user))).andExpect(status().isForbidden());
            }
        }
    }

    // ---------- home and list ----------

    @Test
    void verifiedRecipientSeesBestMatchesOnTheHomePage() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("Warm lentil soup");

        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/home"))
                .andExpect(content().string(containsString("Warm lentil soup")))
                .andExpect(content().string(containsString("Why is this recommended?")))
                .andExpect(content().string(containsString("Check your address")));
    }

    @Test
    void thePageExplainsWhyDonationsAreHiddenWithoutNamingThem() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation cold = availableDonation("Secret cold dessert");
        cold.setStorageRequirement(com.mealrelay.entity.StorageRequirement.REFRIGERATED);
        donationRepository.saveAndFlush(cold);
        availableDonation("Plain rice");

        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Plain rice")))
                .andExpect(content().string(containsString("Some open donations are hidden from you")))
                .andExpect(content().string(containsString("Needs refrigeration, which your organization does not have")))
                .andExpect(content().string(containsString("href=\"/recipient/profile\"")))
                .andExpect(content().string(not(containsString("Secret cold dessert"))));
    }

    @Test
    void noHiddenNoticeWhenNothingIsHidden() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("Plain rice");

        for (String page : new String[] {"/recipient/donations", "/recipient/home"}) {
            mockMvc.perform(get(page).with(signedIn(recipient)))
                    .andExpect(content().string(not(containsString("Some open donations are hidden"))));
        }
    }

    @Test
    void theHomeNoticeAppearsOnlyWhenThereAreNoMatchesToShow() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation cold = availableDonation("Cold only");
        cold.setStorageRequirement(com.mealrelay.entity.StorageRequirement.REFRIGERATED);
        donationRepository.saveAndFlush(cold);

        // nothing to show: the home page explains why
        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(content().string(containsString("No donations match right now")))
                .andExpect(content().string(containsString("Some open donations are hidden from you")));

        // something to show: the home page stays quiet, the full list still explains
        availableDonation("Plain rice");
        mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                .andExpect(content().string(not(containsString("Some open donations are hidden"))));
        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(content().string(containsString("Some open donations are hidden from you")));
    }

    @Test
    void unverifiedRecipientSeesANoticeAndNoDonations() throws Exception {
        availableDonation("Hidden from pending");
        for (VerificationStatus status : new VerificationStatus[] {VerificationStatus.PENDING,
                VerificationStatus.REJECTED, VerificationStatus.SUSPENDED}) {
            User recipient = saveRecipient(status);

            mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(containsString("Only verified recipient organizations")))
                    .andExpect(content().string(not(containsString("Hidden from pending"))));
            mockMvc.perform(get("/recipient/home").with(signedIn(recipient)))
                    .andExpect(status().isOk())
                    .andExpect(content().string(not(containsString("Hidden from pending"))));
        }
    }

    @Test
    void listShowsEligibleDonationsWithTheirExplanationAndScore() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("Vegetable pulao");

        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/donations"))
                .andExpect(content().string(containsString("Vegetable pulao")))
                .andExpect(content().string(containsString(" / 100")))
                .andExpect(content().string(containsString("Distance")))
                .andExpect(content().string(containsString("Urgency")));
    }

    @Test
    void ineligibleDonationsNeverAppear() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User donor = saveUser(Role.DONOR);
        for (DonationStatus status : DonationStatus.values()) {
            if (status != DonationStatus.AVAILABLE) {
                FoodDonation donation = saveDonation(donor, status);
                donation.setTitle("Should-not-show-" + status);
                donationRepository.saveAndFlush(donation);
            }
        }

        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(not(containsString("Should-not-show"))))
                .andExpect(content().string(containsString("No donations match")));
    }

    @Test
    void filtersAreApplied() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("Cooked rice");
        FoodDonation bread = availableDonation("Fresh bread");
        bread.setFoodCategory(FoodCategory.BAKERY);
        donationRepository.saveAndFlush(bread);

        mockMvc.perform(get("/recipient/donations").param("category", "BAKERY").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Fresh bread")))
                .andExpect(content().string(not(containsString("Cooked rice"))));
    }

    @Test
    void invalidFilterValuesAreRejectedNotPassedOn() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get("/recipient/donations").param("sort", "bogus; DROP TABLE users").with(signedIn(recipient)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/recipient/donations").param("category", "NOT_A_CATEGORY").with(signedIn(recipient)))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/recipient/donations").param("minQuantity", "abc").with(signedIn(recipient)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void absurdPagingValuesAreClamped() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("Soup");

        mockMvc.perform(get("/recipient/donations").param("page", "-5").param("size", "100000").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(model().attribute("page", org.hamcrest.Matchers.hasProperty("size", org.hamcrest.Matchers.is(50))));
    }

    @Test
    void donorSuppliedTextIsEscapedAndNeverRunsAsScript() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        availableDonation("<script>alert(1)</script>");

        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(content().string(not(containsString("<script>alert(1)</script>"))))
                .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")));
    }

    // ---------- detail ----------

    @Test
    void detailShowsHandlingInformationButNotTheExactAddress() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = availableDonation("Stew");
        donation.setPickupAddressLine("77 Secret Lane");
        donation.setHandlingNotes("Keep covered");
        donation.setAllergenInfo("Contains celery");
        donationRepository.saveAndFlush(donation);

        mockMvc.perform(get("/recipient/donations/" + donation.getId()).with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Stew")))
                .andExpect(content().string(containsString("Keep covered")))
                .andExpect(content().string(containsString("Contains celery")))
                .andExpect(content().string(containsString("Why is this recommended?")))
                .andExpect(content().string(not(containsString("77 Secret Lane"))));
        mockMvc.perform(get("/recipient/donations").with(signedIn(recipient)))
                .andExpect(content().string(not(containsString("77 Secret Lane"))));
    }

    @Test
    void detailOfAnIneligibleOrMissingDonationIsNotFound() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation reserved = saveDonation(saveUser(Role.DONOR), DonationStatus.RESERVED);

        mockMvc.perform(get("/recipient/donations/" + reserved.getId()).with(signedIn(recipient)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/recipient/donations/999999999").with(signedIn(recipient)))
                .andExpect(status().isNotFound());
    }

    @Test
    void detailIsForbiddenForUnverifiedRecipients() throws Exception {
        FoodDonation donation = availableDonation("Stew");
        User pending = saveRecipient(VerificationStatus.PENDING);

        mockMvc.perform(get("/recipient/donations/" + donation.getId()).with(signedIn(pending)))
                .andExpect(status().isForbidden());
    }

    @Test
    void viewingNeverReservesTheDonation() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = availableDonation("Stew");

        mockMvc.perform(get("/recipient/donations/" + donation.getId()).with(signedIn(recipient))).andExpect(status().isOk());
        donationRepository.flush();

        assertThat(donationRepository.findById(donation.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.AVAILABLE);
    }

    // ---------- profile ----------

    @Test
    void profilePageShowsTheCurrentValues() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get("/recipient/profile").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/profile"))
                .andExpect(content().string(containsString("Refrigerator or cold room")));
    }

    @Test
    void profilePostWithoutCsrfTokenIsRejected() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").param("maxTravelKm", "10").with(signedIn(recipient)))
                .andExpect(status().isForbidden());
    }

    @Test
    void savingTheProfileUpdatesTheOrganization() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune").param("maxTravelKm", "12")
                        .param("hasRefrigeration", "true").param("preferredCategories", "BAKERY", "DAIRY")
                        .param("contactPhone", "020 5555 0100"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/recipient/profile"));
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getMaxTravelKm()).isEqualTo(12);
        assertThat(saved.isHasRefrigeration()).isTrue();
        assertThat(saved.isHasFreezer()).isFalse();
        assertThat(saved.getPreferredCategories()).containsExactlyInAnyOrder(FoodCategory.BAKERY, FoodCategory.DAIRY);
    }

    @Test
    void untickedCheckboxTurnsTheOptionOff() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Organization organization = recipient.getOrganization();
        organization.setMatchingProfile(null, true, true, java.util.EnumSet.noneOf(FoodCategory.class));
        organizations.saveAndFlush(organization);

        // the browser sends the hidden marker fields but no value for unticked boxes
        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune")
                        .param("_hasRefrigeration", "on").param("_hasFreezer", "on"))
                .andExpect(status().is3xxRedirection());
        organizations.flush();

        Organization saved = organizations.findById(organization.getId()).orElseThrow();
        assertThat(saved.isHasRefrigeration()).isFalse();
        assertThat(saved.isHasFreezer()).isFalse();
    }

    @Test
    void profileFormCannotChangeVerificationStatusOrOtherProtectedFields() throws Exception {
        User recipient = saveRecipient(VerificationStatus.PENDING);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune")
                        .param("maxTravelKm", "10").param("verificationStatus", "VERIFIED")
                        .param("organizationType", "DONOR").param("name", "Hacked").param("id", "1"))
                .andExpect(status().is3xxRedirection());
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
        assertThat(saved.getName()).isNotEqualTo("Hacked");
        assertThat(saved.getMaxTravelKm()).isEqualTo(10);
    }

    @Test
    void invalidProfileIsShownAgainWithMessagesAndNothingIsSaved() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "").param("city", "Pune").param("maxTravelKm", "9999"))
                .andExpect(status().isOk())
                .andExpect(view().name("recipient/profile"))
                .andExpect(model().attributeHasFieldErrors("form", "addressLine", "maxTravelKm"))
                .andExpect(content().string(containsString("Please fix the highlighted fields.")));
        organizations.flush();

        assertThat(organizations.findById(recipient.getOrganization().getId()).orElseThrow().getMaxTravelKm()).isNull();
    }

    @Test
    void notANumberInTheProfileFormIsAFieldErrorNotAServerError() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune").param("maxTravelKm", "ten"))
                .andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("form", "maxTravelKm"));
    }

    @Test
    void theProfileFormAsksForAnAddressNotCoordinates() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(get("/recipient/profile").with(signedIn(recipient)))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("name=\"addressLine\"")))
                .andExpect(content().string(containsString("name=\"city\"")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Latitude"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("Longitude"))));
    }

    @Test
    void coordinatesPostedByHandAreIgnored() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune")
                        .param("latitude", "1.5").param("longitude", "2.5"))
                .andExpect(status().is3xxRedirection());
        organizations.flush();

        Organization saved = organizations.findById(recipient.getOrganization().getId()).orElseThrow();
        assertThat(saved.getLatitude()).isNull();
        assertThat(saved.getLongitude()).isNull();
    }

    @Test
    void anAddressThatCannotBeLocatedShowsAWarningAfterSaving() throws Exception {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        mockMvc.perform(post("/recipient/profile").with(csrf()).with(signedIn(recipient))
                        .param("addressLine", "12 River Road").param("city", "Pune"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("success", "warning"));
    }
}
