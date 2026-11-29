package com.mealrelay.service.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.dto.MatchReason;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The scoring and exclusion rules as plain functions: no database, no Spring, fixed clock. */
class MatchScorerTests {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");
    private static final double KM_PER_DEGREE = 111.195;
    private static final double HOME_LAT = 18.5;
    private static final double HOME_LON = 73.8;

    private final MatchingProperties properties = new MatchingProperties(
            new MatchingProperties.Weights(30, 20, 25, 15, 10), 25, 30, 30, 6, 500);
    private final MatchScorer scorer = new MatchScorer(properties, new HaversineDistanceCalculator());

    // ---------- builders ----------

    private static RecipientProfile recipient() {
        return new RecipientProfile(1L, new Coordinates(HOME_LAT, HOME_LON), null, false, false, Set.of());
    }

    private static RecipientProfile recipientWithoutLocation() {
        return new RecipientProfile(1L, null, null, false, false, Set.of());
    }

    private static BigDecimal latitudeKmNorth(double km) {
        return BigDecimal.valueOf(HOME_LAT + km / KM_PER_DEGREE).setScale(6, RoundingMode.HALF_UP);
    }

    /** An available, ambient donation five hours from its deadline, located the given distance north of home. */
    private static FoodDonation donation(double kmAway, long minutesToDeadline) {
        FoodDonation donation = new FoodDonation(null, "Rice", FoodCategory.COOKED_MEALS, new BigDecimal("10"),
                QuantityUnit.KILOGRAM, NOW.minus(1, ChronoUnit.HOURS), StorageRequirement.AMBIENT, "1 Street", "Pune",
                NOW.plus(minutesToDeadline, ChronoUnit.MINUTES));
        donation.setStatus(DonationStatus.AVAILABLE);
        donation.setPickupCoordinates(latitudeKmNorth(kmAway), BigDecimal.valueOf(HOME_LON));
        return donation;
    }

    private static FoodDonation donationWithoutLocation(long minutesToDeadline) {
        FoodDonation donation = donation(0, minutesToDeadline);
        donation.setPickupCoordinates(null, null);
        return donation;
    }

    private MatchEvaluation evaluate(RecipientProfile recipient, FoodDonation donation) {
        return scorer.evaluate(recipient, donation, NOW, null, null);
    }

    private static MatchReason reason(MatchEvaluation evaluation, String factor) {
        return evaluation.reasons().stream().filter(r -> r.factor().equals(factor)).findFirst().orElseThrow();
    }

    // ---------- exclusions ----------

    @Test
    void onlyAvailableDonationsAreEligible() {
        for (DonationStatus status : DonationStatus.values()) {
            FoodDonation donation = donation(1, 300);
            donation.setStatus(status);
            MatchEvaluation result = evaluate(recipient(), donation);
            assertThat(result.eligible()).as(status.name()).isEqualTo(status == DonationStatus.AVAILABLE);
        }
    }

    @Test
    void deadlineThatIsNowOrEarlierIsExcluded() {
        assertThat(evaluate(recipient(), donation(1, 0)).eligible()).isFalse();
        assertThat(evaluate(recipient(), donation(1, -1)).eligible()).isFalse();
        assertThat(evaluate(recipient(), donation(1, 0)).exclusionReason()).contains("deadline has passed");
    }

    @Test
    void needsAtLeastTheHandoverBufferWhenDistanceIsUnknown() {
        assertThat(evaluate(recipientWithoutLocation(), donationWithoutLocation(29)).eligible()).isFalse();
        assertThat(evaluate(recipientWithoutLocation(), donationWithoutLocation(30)).eligible()).isTrue();
    }

    @Test
    void travelTimePlusBufferMustFitBeforeTheDeadline() {
        // 20 km at 30 km/h = 40 minutes, plus a 30 minute buffer = 70 minutes
        assertThat(evaluate(recipient(), donation(20, 69)).eligible()).isFalse();
        assertThat(evaluate(recipient(), donation(20, 69)).exclusionReason()).contains("before the deadline");
        assertThat(evaluate(recipient(), donation(20, 71)).eligible()).isTrue();
    }

    @Test
    void ownTravelLimitIsRespectedAndOverridesTheDefault() {
        RecipientProfile limitedTo5 = new RecipientProfile(1L, new Coordinates(HOME_LAT, HOME_LON), 5, false, false, Set.of());
        assertThat(evaluate(limitedTo5, donation(4, 600)).eligible()).isTrue();
        MatchEvaluation tooFar = evaluate(limitedTo5, donation(6, 600));
        assertThat(tooFar.eligible()).isFalse();
        assertThat(tooFar.exclusionReason()).contains("5 km");
    }

    @Test
    void defaultTravelLimitAppliesWhenNoneIsSet() {
        assertThat(evaluate(recipient(), donation(24, 600)).eligible()).isTrue();
        assertThat(evaluate(recipient(), donation(26, 600)).eligible()).isFalse();
    }

    @Test
    void unknownLocationIsNotExcludedByTravelLimit() {
        assertThat(evaluate(recipientWithoutLocation(), donation(500, 600)).eligible()).isTrue();
        assertThat(evaluate(recipient(), donationWithoutLocation(600)).eligible()).isTrue();
    }

    @Test
    void refrigeratedFoodNeedsRefrigerationOrAFreezer() {
        FoodDonation donation = donation(1, 600);
        donation.setStorageRequirement(StorageRequirement.REFRIGERATED);

        assertThat(evaluate(recipient(), donation).eligible()).isFalse();
        assertThat(evaluate(new RecipientProfile(1L, null, null, true, false, Set.of()), donation).eligible()).isTrue();
        assertThat(evaluate(new RecipientProfile(1L, null, null, false, true, Set.of()), donation).eligible()).isTrue();
    }

    @Test
    void frozenFoodNeedsAFreezerSpecifically() {
        FoodDonation donation = donation(1, 600);
        donation.setStorageRequirement(StorageRequirement.FROZEN);

        assertThat(evaluate(new RecipientProfile(1L, null, null, true, false, Set.of()), donation).eligible()).isFalse();
        assertThat(evaluate(new RecipientProfile(1L, null, null, false, true, Set.of()), donation).eligible()).isTrue();
    }

    @Test
    void ambientAndHotFoodNeedNoEquipment() {
        for (StorageRequirement requirement : new StorageRequirement[] {StorageRequirement.AMBIENT, StorageRequirement.HOT_HELD}) {
            FoodDonation donation = donation(1, 600);
            donation.setStorageRequirement(requirement);
            assertThat(evaluate(recipient(), donation).eligible()).as(requirement.name()).isTrue();
        }
    }

    // ---------- scoring ----------

    @Test
    void nearerDonationScoresHigherAllElseEqual() {
        int near = evaluate(recipient(), donation(2, 600)).score();
        int far = evaluate(recipient(), donation(20, 600)).score();
        assertThat(near).isGreaterThan(far);
    }

    @Test
    void moreUrgentDonationScoresHigher() {
        int urgent = evaluate(recipient(), donation(2, 120)).score();
        int relaxed = evaluate(recipient(), donation(2, 24 * 60)).score();
        assertThat(urgent).isGreaterThan(relaxed);
    }

    @Test
    void urgencyIsFullInsideTheWindowAndShrinksOutsideIt() {
        MatchReason inside = reason(evaluate(recipient(), donation(2, 6 * 60)), "Urgency");
        MatchReason outside = reason(evaluate(recipient(), donation(2, 12 * 60)), "Urgency");

        assertThat(inside.points()).isEqualTo(inside.maxPoints());
        assertThat(outside.points()).isEqualTo(round1(inside.maxPoints() / 2));
    }

    @Test
    void preferredCategoryScoresHigherThanOthersAndNoPreferenceIsNeutral() {
        FoodDonation donation = donation(2, 600);
        RecipientProfile likes = new RecipientProfile(1L, new Coordinates(HOME_LAT, HOME_LON), null, false, false,
                EnumSet.of(FoodCategory.COOKED_MEALS));
        RecipientProfile dislikes = new RecipientProfile(1L, new Coordinates(HOME_LAT, HOME_LON), null, false, false,
                EnumSet.of(FoodCategory.BAKERY));

        MatchReason preferred = reason(evaluate(likes, donation), "Food category");
        MatchReason other = reason(evaluate(dislikes, donation), "Food category");
        MatchReason neutral = reason(evaluate(recipient(), donation), "Food category");

        assertThat(preferred.points()).isEqualTo(preferred.maxPoints());
        assertThat(other.points()).isZero();
        assertThat(neutral.points()).isEqualTo(round1(neutral.maxPoints() / 2));
    }

    @Test
    void quantityCloserToTheRequestScoresHigher() {
        FoodDonation donation = donation(2, 600); // 10 kg
        MatchReason exact = reason(scorer.evaluate(recipient(), donation, NOW, new BigDecimal("10"), QuantityUnit.KILOGRAM), "Quantity");
        MatchReason double_ = reason(scorer.evaluate(recipient(), donation, NOW, new BigDecimal("20"), QuantityUnit.KILOGRAM), "Quantity");
        MatchReason noRequest = reason(evaluate(recipient(), donation), "Quantity");

        assertThat(exact.points()).isEqualTo(exact.maxPoints());
        assertThat(double_.points()).isEqualTo(round1(exact.maxPoints() / 2));
        assertThat(noRequest.points()).isEqualTo(round1(exact.maxPoints() / 2));
    }

    @Test
    void requestInADifferentUnitIsNotComparedAndSaysSo() {
        MatchReason reason = reason(scorer.evaluate(recipient(), donation(2, 600), NOW, new BigDecimal("10"),
                QuantityUnit.PORTION), "Quantity");

        assertThat(reason.points()).isEqualTo(round1(reason.maxPoints() / 2));
        assertThat(reason.text()).contains("neutral");
    }

    @Test
    void unknownDistanceIsNeutralAndExplained() {
        MatchEvaluation result = evaluate(recipientWithoutLocation(), donation(2, 600));
        MatchReason distance = reason(result, "Distance");

        assertThat(result.distanceKm()).isNull();
        assertThat(distance.points()).isEqualTo(round1(distance.maxPoints() / 2));
        assertThat(distance.text()).contains("unknown");
    }

    @Test
    void aPerfectMatchScoresExactly100() {
        RecipientProfile profile = new RecipientProfile(1L, new Coordinates(HOME_LAT, HOME_LON), null, false, false,
                EnumSet.of(FoodCategory.COOKED_MEALS));
        MatchEvaluation result = scorer.evaluate(profile, donation(0, 120), NOW, new BigDecimal("10"), QuantityUnit.KILOGRAM);

        assertThat(result.score()).isEqualTo(100);
    }

    @Test
    void scoreStaysWithin0And100AndExplanationLinesAddUpToIt() {
        MatchEvaluation result = evaluate(recipient(), donation(7, 400));

        double sum = result.reasons().stream().mapToDouble(MatchReason::points).sum();
        assertThat(result.score()).isBetween(0, 100);
        assertThat(Math.abs(sum - result.score())).isLessThan(1.0);
        assertThat(result.reasons()).extracting(MatchReason::factor)
                .containsExactly("Distance", "Quantity", "Urgency", "Food category", "Storage");
        assertThat(result.reasons().stream().mapToDouble(MatchReason::maxPoints).sum()).isCloseTo(100.0,
                org.assertj.core.data.Offset.offset(0.5));
        assertThat(result.reasons()).allSatisfy(r -> assertThat(r.text()).isNotBlank());
    }

    @Test
    void sameInputsAlwaysGiveTheSameResult() {
        FoodDonation donation = donation(7, 400);
        assertThat(evaluate(recipient(), donation)).isEqualTo(evaluate(recipient(), donation));
    }

    @Test
    void weightsAreConfigurable() {
        MatchingProperties onlyDistance = new MatchingProperties(
                new MatchingProperties.Weights(1, 0, 0, 0, 0), 25, 30, 30, 6, 500);
        MatchScorer distanceOnly = new MatchScorer(onlyDistance, new HaversineDistanceCalculator());

        // 12.5 km of a 25 km limit leaves half of the distance factor
        assertThat(distanceOnly.evaluate(recipient(), donation(12.5, 600), NOW, null, null).score()).isEqualTo(50);
        assertThat(distanceOnly.evaluate(recipient(), donation(0, 600), NOW, null, null).score()).isEqualTo(100);
    }

    @Test
    void settingsThatWouldBreakTheMathAreRefused() {
        assertThatThrownBy(() -> new MatchingProperties.Weights(-1, 1, 1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MatchingProperties.Weights(0, 0, 0, 0, 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MatchingProperties(new MatchingProperties.Weights(1, 1, 1, 1, 1), 0, 30, 30, 6, 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MatchingProperties(new MatchingProperties.Weights(1, 1, 1, 1, 1), 25, 0, 30, 6, 500))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void durationIsFormattedForPeople() {
        assertThat(MatchScorer.duration(45)).isEqualTo("45 min");
        assertThat(MatchScorer.duration(120)).isEqualTo("2 h");
        assertThat(MatchScorer.duration(135)).isEqualTo("2 h 15 min");
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }
}
