package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A pickup waiting for a volunteer. It shows only the cities: the exact addresses and phone numbers appear
 * only after a volunteer accepts the pickup.
 */
public record PickupTaskView(
        Long reservationId,
        String donationTitle,
        FoodCategory foodCategory,
        BigDecimal quantity,
        QuantityUnit unit,
        StorageRequirement storageRequirement,
        String handlingNotes,
        String allergenInfo,
        LocalDateTime pickupDeadline,
        String pickupCity,
        String recipientName,
        String deliveryCity) {
}
