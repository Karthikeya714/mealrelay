package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.HiddenReason;
import com.mealrelay.dto.MatchCriteria;
import com.mealrelay.dto.MatchSort;
import com.mealrelay.dto.Recommendation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.DonationReservationRepository;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.test.context.support.WithMockUser;

/** Eligibility, ranking, filters and paging against the real database. The session role is RECIPIENT. */
@WithMockUser(roles = "RECIPIENT")
class MatchingServiceTests extends IntegrationTestBase {

    private static final double KM_PER_DEGREE = 111.195;
    private static final double HOME_LAT = 18.5;
    private static final double HOME_LON = 73.8;

    @Autowired
    private MatchingService service;
    @Autowired
    private DonationReservationRepository reservations;

    private User donor;

    private User recipientAtHome() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Organization organization = recipient.getOrganization();
        organization.setCoordinates(BigDecimal.valueOf(HOME_LAT), BigDecimal.valueOf(HOME_LON));
        organizations.saveAndFlush(organization);
        return recipient;
    }

    private FoodDonation available(String title) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle(title);
        return donationRepository.saveAndFlush(donation);
    }

    private FoodDonation availableKmAway(String title, double km) {
        FoodDonation donation = available(title);
        donation.setPickupCoordinates(BigDecimal.valueOf(HOME_LAT + km / KM_PER_DEGREE).setScale(6, RoundingMode.HALF_UP),
                BigDecimal.valueOf(HOME_LON));
        return donationRepository.saveAndFlush(donation);
    }

    private static List<String> titles(Page<Recommendation> page) {
        return page.getContent().stream().map(Recommendation::title).toList();
    }

    // ---------- eligibility ----------

    @Test
    void onlyAvailableDonationsAppear() {
        User recipient = recipientAtHome();
        available("Visible");
        for (DonationStatus status : DonationStatus.values()) {
            if (status != DonationStatus.AVAILABLE) {
                FoodDonation hidden = saveDonation(donor, status);
                hidden.setTitle("Hidden " + status);
                donationRepository.saveAndFlush(hidden);
            }
        }

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("Visible");
    }

    @Test
    void availableDonationPastItsDeadlineIsExcluded() {
        User recipient = recipientAtHome();
        FoodDonation late = available("Too late");
        late.setPickupDeadline(Instant.now().minus(1, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(late);
        available("In time");

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("In time");
    }

    @Test
    void donationsFromDisabledDonorsAreExcluded() {
        User recipient = recipientAtHome();
        available("From active donor");
        User disabled = saveUser(Role.DONOR);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        FoodDonation hidden = saveDonation(disabled, DonationStatus.AVAILABLE);
        hidden.setTitle("From disabled donor");
        donationRepository.saveAndFlush(hidden);

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("From active donor");
    }

    @Test
    void donationsNeedingEquipmentTheRecipientLacksAreHiddenUntilItIsDeclared() {
        User recipient = recipientAtHome();
        FoodDonation cold = available("Dairy");
        cold.setStorageRequirement(StorageRequirement.REFRIGERATED);
        donationRepository.saveAndFlush(cold);

        assertThat(service.recommend(recipient.getId(), MatchCriteria.defaults()).getTotalElements()).isZero();

        recipient.getOrganization().setMatchingProfile(null, true, false, EnumSet.noneOf(FoodCategory.class));
        organizations.saveAndFlush(recipient.getOrganization());

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("Dairy");
    }

    @Test
    void recipientsBeyondTheirTravelLimitDoNotSeeFarDonations() {
        User recipient = recipientAtHome();
        recipient.getOrganization().setMatchingProfile(5, false, false, EnumSet.noneOf(FoodCategory.class));
        organizations.saveAndFlush(recipient.getOrganization());
        availableKmAway("Near", 2);
        availableKmAway("Far", 8);

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("Near");
    }

    // ---------- who may ask ----------

    @Test
    void unverifiedOrganizationsGetNothing() {
        available("Anything");
        for (VerificationStatus status : new VerificationStatus[] {VerificationStatus.PENDING,
                VerificationStatus.REJECTED, VerificationStatus.SUSPENDED}) {
            User recipient = saveRecipient(status);
            assertThatThrownBy(() -> service.recommend(recipient.getId(), MatchCriteria.defaults()))
                    .as(status.name()).isInstanceOf(OrganizationNotVerifiedException.class);
            assertThatThrownBy(() -> service.topRecommendations(recipient.getId(), 3))
                    .as(status.name()).isInstanceOf(OrganizationNotVerifiedException.class);
        }
    }

    @Test
    void disabledRecipientGetsNothing() {
        User recipient = recipientAtHome();
        recipient.setEnabled(false);
        users.saveAndFlush(recipient);

        assertThatThrownBy(() -> service.recommend(recipient.getId(), MatchCriteria.defaults()))
                .isInstanceOf(OrganizationNotVerifiedException.class);
    }

    @Test
    void otherRolesAreRefusedByTheServiceItself() {
        User recipient = recipientAtHome();
        assertDeniedFor("DONOR", recipient);
        assertDeniedFor("VOLUNTEER", recipient);
        assertDeniedFor("ADMIN", recipient);
    }

    private void assertDeniedFor(String role, User recipient) {
        var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new org.springframework.security.authentication.TestingAuthenticationToken("x", "x", "ROLE_" + role));
        var previous = org.springframework.security.core.context.SecurityContextHolder.getContext();
        org.springframework.security.core.context.SecurityContextHolder.setContext(context);
        try {
            assertThatThrownBy(() -> service.recommend(recipient.getId(), MatchCriteria.defaults()))
                    .as(role).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.get(recipient.getId(), 1L))
                    .as(role).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.hiddenReasons(recipient.getId(), MatchCriteria.defaults()))
                    .as(role).isInstanceOf(AccessDeniedException.class);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.setContext(previous);
        }
    }

    // ---------- ranking ----------

    @Test
    void nearerDonationRanksFirstAndOrderIsStable() {
        User recipient = recipientAtHome();
        availableKmAway("Far", 15);
        availableKmAway("Near", 1);
        availableKmAway("Middle", 8);

        List<String> first = titles(service.recommend(recipient.getId(), MatchCriteria.defaults()));
        List<String> second = titles(service.recommend(recipient.getId(), MatchCriteria.defaults()));

        assertThat(first).containsExactly("Near", "Middle", "Far");
        assertThat(second).isEqualTo(first);
    }

    @Test
    void equalScoresAreOrderedByDeadlineThenId() {
        User recipient = recipientAtHome();
        FoodDonation a = available("A");
        FoodDonation b = available("B");
        FoodDonation c = available("C");
        Instant sameDeadline = Instant.now().plus(3, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        for (FoodDonation donation : List.of(a, b, c)) {
            donation.setPickupDeadline(sameDeadline);
            donationRepository.saveAndFlush(donation);
        }

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("A", "B", "C");
    }

    @Test
    void preferredCategoryOutranksOthersWithEverythingElseEqual() {
        User recipient = recipientAtHome();
        recipient.getOrganization().setMatchingProfile(null, false, false, EnumSet.of(FoodCategory.BAKERY));
        organizations.saveAndFlush(recipient.getOrganization());
        available("Meals");
        FoodDonation bread = available("Bread");
        bread.setFoodCategory(FoodCategory.BAKERY);
        donationRepository.saveAndFlush(bread);

        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("Bread", "Meals");
    }

    @Test
    void everyRecommendationExplainsItself() {
        User recipient = recipientAtHome();
        availableKmAway("Curry", 3);

        Recommendation result = service.recommend(recipient.getId(), MatchCriteria.defaults()).getContent().get(0);

        assertThat(result.reasons()).hasSize(5).allSatisfy(reason -> assertThat(reason.text()).isNotBlank());
        assertThat(result.score()).isBetween(1, 100);
        assertThat(result.distanceKm()).isBetween(2.9, 3.1);
        assertThat(result.pickupCity()).isEqualTo("Pune");
    }

    // ---------- filters ----------

    @Test
    void filtersByCategory() {
        User recipient = recipientAtHome();
        available("Meals");
        FoodDonation bread = available("Bread");
        bread.setFoodCategory(FoodCategory.BAKERY);
        donationRepository.saveAndFlush(bread);

        MatchCriteria criteria = new MatchCriteria(FoodCategory.BAKERY, null, null, null, null, null, null, null, 0, 10);
        assertThat(titles(service.recommend(recipient.getId(), criteria))).containsExactly("Bread");
    }

    @Test
    void quantityFilterBoundariesAreInclusive() {
        User recipient = recipientAtHome();
        for (String quantity : new String[] {"4.999", "5", "10", "10.001"}) {
            FoodDonation donation = available("Q" + quantity);
            donation.setQuantity(new BigDecimal(quantity));
            donationRepository.saveAndFlush(donation);
        }

        MatchCriteria criteria = new MatchCriteria(null, new BigDecimal("5"), new BigDecimal("10"), null, null, null,
                null, MatchSort.DEADLINE, 0, 10);
        assertThat(titles(service.recommend(recipient.getId(), criteria))).containsExactlyInAnyOrder("Q5", "Q10");
    }

    @Test
    void deadlineFilterKeepsOnlyDonationsClosingWithinTheWindow() {
        User recipient = recipientAtHome();
        FoodDonation soon = available("Soon");
        soon.setPickupDeadline(Instant.now().plus(90, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(soon);
        FoodDonation later = available("Later");
        later.setPickupDeadline(Instant.now().plus(10, ChronoUnit.HOURS));
        donationRepository.saveAndFlush(later);

        MatchCriteria criteria = new MatchCriteria(null, null, null, 2, null, null, null, null, 0, 10);
        assertThat(titles(service.recommend(recipient.getId(), criteria))).containsExactly("Soon");
    }

    // ---------- explaining what is hidden ----------

    @Test
    void hiddenDonationsAreExplainedByReasonWithCounts() {
        User recipient = recipientAtHome();
        for (String title : new String[]{"Cold one", "Cold two"}) {
            FoodDonation cold = availableKmAway(title, 2);
            cold.setStorageRequirement(StorageRequirement.REFRIGERATED);
            donationRepository.saveAndFlush(cold);
        }
        availableKmAway("Too far", 80);
        availableKmAway("Visible", 3);

        List<HiddenReason> hidden = service.hiddenReasons(recipient.getId(), MatchCriteria.defaults());

        assertThat(hidden).extracting(HiddenReason::count).containsExactly(2L, 1L);
        assertThat(hidden.get(0).reason()).isEqualTo("Needs refrigeration, which your organization does not have");
        assertThat(hidden.get(1).reason()).startsWith("Farther than your travel limit of");
        assertThat(titles(service.recommend(recipient.getId(), MatchCriteria.defaults()))).containsExactly("Visible");
    }

    @Test
    void theCountsAddUpWithWhatIsShown() {
        User recipient = recipientAtHome();
        availableKmAway("Near", 3);
        availableKmAway("Far", 90);
        FoodDonation frozen = availableKmAway("Frozen", 4);
        frozen.setStorageRequirement(StorageRequirement.FROZEN);
        donationRepository.saveAndFlush(frozen);

        long shown = service.recommend(recipient.getId(), MatchCriteria.defaults()).getTotalElements();
        long hidden = service.hiddenReasons(recipient.getId(), MatchCriteria.defaults()).stream().mapToLong(HiddenReason::count).sum();

        assertThat(shown).isEqualTo(1);
        assertThat(hidden).isEqualTo(2);
    }

    @Test
    void nothingIsHiddenWhenEverythingMatches() {
        User recipient = recipientAtHome();
        availableKmAway("Near", 3);

        assertThat(service.hiddenReasons(recipient.getId(), MatchCriteria.defaults())).isEmpty();
    }

    @Test
    void theDistanceFilterTheRecipientChoseIsExplainedToo() {
        User recipient = recipientAtHome();
        availableKmAway("Near", 3);
        availableKmAway("Medium", 12);
        MatchCriteria within5 = new MatchCriteria(null, null, null, null, 5, null, null, null, 0, 10);

        List<HiddenReason> hidden = service.hiddenReasons(recipient.getId(), within5);

        assertThat(hidden).hasSize(1);
        assertThat(hidden.get(0).reason()).contains("\"Within\" distance you chose (5 km)");
    }

    @Test
    void hiddenReasonsNeverRevealWhichDonationsTheyAre() {
        User recipient = recipientAtHome();
        FoodDonation secret = availableKmAway("Very Secret Title", 90);
        secret.setPickupAddressLine("Secret Lane 99");
        donationRepository.saveAndFlush(secret);

        String shown = service.hiddenReasons(recipient.getId(), MatchCriteria.defaults()).toString();

        assertThat(shown).doesNotContain("Very Secret Title").doesNotContain("Secret Lane");
    }

    @Test
    void hiddenReasonsFollowTheSameRulesForUnverifiedAndOtherRoles() {
        User unverified = saveRecipient(VerificationStatus.PENDING);
        User recipient = recipientAtHome();

        org.junit.jupiter.api.Assertions.assertThrows(com.mealrelay.exception.OrganizationNotVerifiedException.class,
                () -> service.hiddenReasons(unverified.getId(), MatchCriteria.defaults()));
        assertDeniedFor("DONOR", recipient);
    }

    @Test
    void distanceFilterLeavesOutFarAndUnknownDistances() {
        User recipient = recipientAtHome();
        availableKmAway("Near", 3);
        availableKmAway("Far", 12);
        available("Unknown");

        MatchCriteria criteria = new MatchCriteria(null, null, null, null, 5, null, null, null, 0, 10);
        assertThat(titles(service.recommend(recipient.getId(), criteria))).containsExactly("Near");
        assertThat(service.recommend(recipient.getId(), MatchCriteria.defaults()).getTotalElements()).isEqualTo(3);
    }

    @Test
    void canSortByDeadlineOrDistanceInsteadOfScore() {
        User recipient = recipientAtHome();
        FoodDonation nearButLate = availableKmAway("Near, late", 1);
        nearButLate.setPickupDeadline(Instant.now().plus(9, ChronoUnit.HOURS));
        donationRepository.saveAndFlush(nearButLate);
        FoodDonation farButSoon = availableKmAway("Far, soon", 10);
        farButSoon.setPickupDeadline(Instant.now().plus(2, ChronoUnit.HOURS));
        donationRepository.saveAndFlush(farButSoon);
        available("No location");

        assertThat(titles(service.recommend(recipient.getId(),
                new MatchCriteria(null, null, null, null, null, null, null, MatchSort.DEADLINE, 0, 10))).get(0))
                .isEqualTo("Far, soon");
        assertThat(titles(service.recommend(recipient.getId(),
                new MatchCriteria(null, null, null, null, null, null, null, MatchSort.DISTANCE, 0, 10))))
                .containsExactly("Near, late", "Far, soon", "No location");
    }

    @Test
    void requestedQuantityChangesTheRankingButNeverTheEligibility() {
        User recipient = recipientAtHome();
        FoodDonation small = availableKmAway("Small", 2);
        small.setQuantity(new BigDecimal("2"));
        donationRepository.saveAndFlush(small);
        FoodDonation big = availableKmAway("Big", 2);
        big.setQuantity(new BigDecimal("40"));
        donationRepository.saveAndFlush(big);

        MatchCriteria wantsForty = new MatchCriteria(null, null, null, null, null, new BigDecimal("40"),
                QuantityUnit.KILOGRAM, null, 0, 10);
        MatchCriteria wantsTwo = new MatchCriteria(null, null, null, null, null, new BigDecimal("2"),
                QuantityUnit.KILOGRAM, null, 0, 10);

        assertThat(titles(service.recommend(recipient.getId(), wantsForty))).containsExactly("Big", "Small");
        assertThat(titles(service.recommend(recipient.getId(), wantsTwo))).containsExactly("Small", "Big");
    }

    // ---------- paging ----------

    @Test
    void pagesDoNotOverlapOrSkipAnything() {
        User recipient = recipientAtHome();
        for (int i = 0; i < 12; i++) {
            availableKmAway("Item " + i, i + 1);
        }

        Page<Recommendation> first = service.recommend(recipient.getId(), pageOf(0, 5));
        Page<Recommendation> second = service.recommend(recipient.getId(), pageOf(1, 5));
        Page<Recommendation> third = service.recommend(recipient.getId(), pageOf(2, 5));
        Page<Recommendation> beyond = service.recommend(recipient.getId(), pageOf(9, 5));

        assertThat(first.getTotalElements()).isEqualTo(12);
        assertThat(first.getTotalPages()).isEqualTo(3);
        assertThat(third.getContent()).hasSize(2);
        assertThat(beyond.getContent()).isEmpty();
        List<String> all = new java.util.ArrayList<>(titles(first));
        all.addAll(titles(second));
        all.addAll(titles(third));
        assertThat(all).doesNotHaveDuplicates().hasSize(12);
    }

    private static MatchCriteria pageOf(int page, int size) {
        return new MatchCriteria(null, null, null, null, null, null, null, null, page, size);
    }

    @Test
    void topRecommendationsReturnsOnlyTheRequestedNumber() {
        User recipient = recipientAtHome();
        for (int i = 0; i < 7; i++) {
            availableKmAway("Item " + i, i + 1);
        }

        assertThat(service.topRecommendations(recipient.getId(), 3)).hasSize(3);
    }

    // ---------- single donation ----------

    @Test
    void getReturnsAnEligibleDonationWithItsExplanation() {
        User recipient = recipientAtHome();
        FoodDonation donation = availableKmAway("Curry", 3);

        Recommendation result = service.get(recipient.getId(), donation.getId());

        assertThat(result.title()).isEqualTo("Curry");
        assertThat(result.reasons()).hasSize(5);
        assertThat(result.donorName()).isEqualTo("Individual donor");
    }

    @Test
    void getTreatsIneligibleAndMissingDonationsTheSame() {
        User recipient = recipientAtHome();
        FoodDonation reserved = saveDonation(saveUser(Role.DONOR), DonationStatus.RESERVED);
        FoodDonation draft = saveDonation(saveUser(Role.DONOR), DonationStatus.DRAFT);

        for (Long id : new Long[] {reserved.getId(), draft.getId(), 999_999_999L}) {
            assertThatThrownBy(() -> service.get(recipient.getId(), id)).isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void getRefusesUnverifiedRecipients() {
        FoodDonation donation = available("Anything");
        User pending = saveRecipient(VerificationStatus.PENDING);

        assertThatThrownBy(() -> service.get(pending.getId(), donation.getId()))
                .isInstanceOf(OrganizationNotVerifiedException.class);
    }

    // ---------- read-only ----------

    @Test
    void matchingNeverReservesOrChangesFood() {
        User recipient = recipientAtHome();
        FoodDonation donation = availableKmAway("Curry", 3);
        long reservationsBefore = reservations.count();
        long auditBefore = auditLogs.count();

        service.recommend(recipient.getId(), MatchCriteria.defaults());
        service.topRecommendations(recipient.getId(), 5);
        service.get(recipient.getId(), donation.getId());
        donationRepository.flush();

        assertThat(donationRepository.findById(donation.getId()).orElseThrow().getStatus())
                .isEqualTo(DonationStatus.AVAILABLE);
        assertThat(reservations.count()).isEqualTo(reservationsBefore);
        assertThat(auditLogs.count()).isEqualTo(auditBefore);
    }
}
