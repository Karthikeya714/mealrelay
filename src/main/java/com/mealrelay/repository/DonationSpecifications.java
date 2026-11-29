package com.mealrelay.repository;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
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
}
