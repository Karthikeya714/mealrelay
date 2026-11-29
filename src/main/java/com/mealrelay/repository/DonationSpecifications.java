package com.mealrelay.repository;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import org.springframework.data.jpa.domain.Specification;

/** Building blocks for filtering donations. All values are bound as query parameters (no string-built SQL). */
public final class DonationSpecifications {

    private DonationSpecifications() {
    }

    public static Specification<FoodDonation> ownedBy(Long donorId) {
        return (root, query, cb) -> cb.equal(root.get("donor").get("id"), donorId);
    }

    public static Specification<FoodDonation> hasStatus(DonationStatus status) {
        return status == null ? null : (root, query, cb) -> cb.equal(root.get("status"), status);
    }

    public static Specification<FoodDonation> hasCategory(FoodCategory category) {
        return category == null ? null : (root, query, cb) -> cb.equal(root.get("foodCategory"), category);
    }

    /** Case-insensitive "title contains text". The characters % and _ in the text match literally. */
    public static Specification<FoodDonation> titleContains(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String escaped = text.toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return (root, query, cb) -> cb.like(cb.lower(root.get("title")), "%" + escaped + "%", '\\');
    }

    /** Pickup deadline strictly later than the given moment (so a deadline equal to "now" has passed). */
    public static Specification<FoodDonation> deadlineAfter(Instant moment) {
        return (root, query, cb) -> cb.greaterThan(root.get("pickupDeadline"), moment);
    }

    public static Specification<FoodDonation> deadlineAtOrBefore(Instant moment) {
        return moment == null ? null : (root, query, cb) -> cb.lessThanOrEqualTo(root.get("pickupDeadline"), moment);
    }

    public static Specification<FoodDonation> quantityAtLeast(BigDecimal minimum) {
        return minimum == null ? null : (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("quantity"), minimum);
    }

    public static Specification<FoodDonation> quantityAtMost(BigDecimal maximum) {
        return maximum == null ? null : (root, query, cb) -> cb.lessThanOrEqualTo(root.get("quantity"), maximum);
    }
}
