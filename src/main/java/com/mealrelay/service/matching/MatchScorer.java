package com.mealrelay.service.matching;

import com.mealrelay.dto.MatchReason;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import org.springframework.stereotype.Component;

/**
 * The matching rules. This is a documented, deterministic, weighted-sum score (see docs/matching.md):
 * the same inputs always give the same result, and nothing here learns from data. It first applies hard
 * exclusions, then scores five factors between 0 and 1, scales each by its configured weight so the total
 * is 0 to 100, and records one explanation line per factor.
 *
 * <p>It never changes any data: ranking food is not the same as reserving it (that is Phase 5).
 */
@Component
public class MatchScorer {

    private static final double NEUTRAL = 0.5;

    private final MatchingProperties properties;
    private final DistanceCalculator distances;

    public MatchScorer(MatchingProperties properties, DistanceCalculator distances) {
        this.properties = properties;
        this.distances = distances;
    }

    /**
     * @param requestedQuantity the amount the recipient wants, or null
     * @param requestedUnit     unit of the requested amount, or null
     */
    public MatchEvaluation evaluate(RecipientProfile recipient, FoodDonation donation, Instant now,
                                    BigDecimal requestedQuantity, QuantityUnit requestedUnit) {
        long minutesLeft = Duration.between(now, donation.getPickupDeadline()).toMinutes();
        Coordinates donationLocation =
                Coordinates.ofNullable(donation.getPickupLatitude(), donation.getPickupLongitude());
        OptionalDouble distance = distances.distanceKm(recipient.location(), donationLocation);
        Double distanceKm = distance.isPresent() ? distance.getAsDouble() : null;

        String exclusion = exclusionReason(recipient, donation, now, distance, minutesLeft);
        if (exclusion != null) {
            return MatchEvaluation.excluded(exclusion, distanceKm, minutesLeft);
        }

        MatchingProperties.Weights w = properties.weights();
        List<MatchReason> raw = new ArrayList<>();
        double total = 0;
        total += add(raw, "Distance", distanceFactor(recipient, distance), w.distance());
        total += add(raw, "Quantity", quantityFactor(donation, requestedQuantity, requestedUnit), w.quantity());
        total += add(raw, "Urgency", urgencyFactor(minutesLeft), w.urgency());
        total += add(raw, "Food category", categoryFactor(recipient, donation), w.category());
        total += add(raw, "Storage", storageFactor(donation), w.storage());

        // Each weight is scaled to a share of 100, so the explanation lines add up to the final score.
        double scale = 100.0 / w.total();
        List<MatchReason> reasons = raw.stream()
                .map(r -> new MatchReason(r.factor(), r.text(), round1(r.points() * scale),
                        round1(r.maxPoints() * scale)))
                .toList();
        int score = (int) Math.round(Math.min(100.0, Math.max(0.0, total * scale)));
        return MatchEvaluation.scored(score, reasons, distanceKm, minutesLeft);
    }

    // ---------- hard exclusions ----------

    private String exclusionReason(RecipientProfile recipient, FoodDonation donation, Instant now,
                                   OptionalDouble distance, long minutesLeft) {
        if (donation.getStatus() != DonationStatus.AVAILABLE) {
            return "Not available";
        }
        if (!donation.getPickupDeadline().isAfter(now)) {
            return "The pickup deadline has passed";
        }
        StorageRequirement storage = donation.getStorageRequirement();
        if (storage == StorageRequirement.REFRIGERATED && !recipient.hasRefrigeration() && !recipient.hasFreezer()) {
            return "Needs refrigeration, which your organization does not have";
        }
        if (storage == StorageRequirement.FROZEN && !recipient.hasFreezer()) {
            return "Needs a freezer, which your organization does not have";
        }
        long neededMinutes = properties.pickupBufferMinutes();
        if (distance.isPresent()) {
            int limit = travelLimitKm(recipient);
            if (distance.getAsDouble() > limit) {
                return "Farther than your travel limit of " + limit + " km";
            }
            neededMinutes += (long) Math.ceil(distance.getAsDouble() / properties.averageSpeedKmh() * 60.0);
        }
        if (minutesLeft < neededMinutes) {
            return "Cannot be collected before the deadline";
        }
        return null;
    }

    private int travelLimitKm(RecipientProfile recipient) {
        return recipient.maxTravelKm() != null ? recipient.maxTravelKm() : properties.defaultMaxDistanceKm();
    }

    // ---------- factors: each gives a value from 0 to 1 and its explanation ----------

    private Factor distanceFactor(RecipientProfile recipient, OptionalDouble distance) {
        if (distance.isEmpty()) {
            return new Factor(NEUTRAL, "Distance is unknown because a location is missing, so this factor is neutral");
        }
        int limit = travelLimitKm(recipient);
        double d = distance.getAsDouble();
        return new Factor(clamp(1.0 - d / limit),
                String.format("About %.1f km away in a straight line (your limit is %d km)", d, limit));
    }

    private Factor quantityFactor(FoodDonation donation, BigDecimal requested, QuantityUnit requestedUnit) {
        if (requested == null || requestedUnit == null) {
            return new Factor(NEUTRAL, "You did not say how much you need, so this factor is neutral");
        }
        if (requestedUnit != donation.getUnit()) {
            return new Factor(NEUTRAL, "Offered in " + donation.getUnit().getLabel() + " but you asked in "
                    + requestedUnit.getLabel() + ", so this factor is neutral");
        }
        BigDecimal offered = donation.getQuantity();
        double closeness = offered.min(requested).divide(offered.max(requested), 6, RoundingMode.HALF_UP)
                .doubleValue();
        return new Factor(closeness, plain(offered) + " " + donation.getUnit().getLabel()
                + " offered, you asked for " + plain(requested) + " " + requestedUnit.getLabel());
    }

    private Factor urgencyFactor(long minutesLeft) {
        long window = properties.urgencyWindowHours() * 60L;
        boolean urgent = minutesLeft <= window;
        double value = urgent ? 1.0 : clamp((double) window / minutesLeft);
        return new Factor(value, "Pickup deadline in " + duration(minutesLeft)
                + (urgent ? ", so it should be collected soon" : ""));
    }

    private Factor categoryFactor(RecipientProfile recipient, FoodDonation donation) {
        if (recipient.preferredCategories().isEmpty()) {
            return new Factor(NEUTRAL, "You have no preferred categories, so this factor is neutral");
        }
        boolean preferred = recipient.preferredCategories().contains(donation.getFoodCategory());
        return new Factor(preferred ? 1.0 : 0.0, donation.getFoodCategory().getLabel()
                + (preferred ? " is one of your preferred categories" : " is not one of your preferred categories"));
    }

    /** Donations that need equipment the recipient lacks were already excluded, so the rest are compatible. */
    private Factor storageFactor(FoodDonation donation) {
        return switch (donation.getStorageRequirement()) {
            case AMBIENT -> new Factor(1.0, "Needs no special storage");
            case HOT_HELD -> new Factor(1.0, "Must be kept hot, so collect and serve promptly");
            case REFRIGERATED -> new Factor(1.0, "Needs refrigeration, which you have");
            case FROZEN -> new Factor(1.0, "Needs a freezer, which you have");
        };
    }

    // ---------- helpers ----------

    private static double add(List<MatchReason> reasons, String factor, Factor f, double weight) {
        reasons.add(new MatchReason(factor, f.text(), f.value() * weight, weight));
        return f.value() * weight;
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static String plain(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }

    static String duration(long minutes) {
        long hours = minutes / 60;
        long mins = minutes % 60;
        if (hours == 0) {
            return mins + " min";
        }
        return mins == 0 ? hours + " h" : hours + " h " + mins + " min";
    }

    private record Factor(double value, String text) {
    }
}
