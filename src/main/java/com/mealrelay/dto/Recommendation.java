package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * An available donation as shown to one recipient, with the reasons it was recommended. The exact pickup
 * address and coordinates are deliberately absent: they are shared only once a donation is reserved.
 *
 * @param score       0 to 100; higher is a better fit
 * @param distanceKm  straight-line distance, or null when either location is unknown
 * @param minutesLeft whole minutes until the pickup deadline at the time of the request
 */
public record Recommendation(
        Long donationId,
        String title,
        String description,
        FoodCategory foodCategory,
        BigDecimal quantity,
        QuantityUnit unit,
        StorageRequirement storageRequirement,
        String handlingNotes,
        String allergenInfo,
        LocalDateTime preparedAt,
        LocalDateTime pickupDeadline,
        String pickupCity,
        String donorName,
        Double distanceKm,
        long minutesLeft,
        int score,
        List<MatchReason> reasons) {
}
