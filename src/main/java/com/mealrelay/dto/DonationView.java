package com.mealrelay.dto;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Read model of a donation for pages. Times are in the application time zone. The booleans are
 * decided by the service, so templates only display them and hold no rules.
 *
 * @param deadlinePassed true when the pickup deadline has passed but the donation is still open
 *                       (automatic expiry arrives in a later phase)
 */
public record DonationView(
        Long id,
        String title,
        String description,
        FoodCategory foodCategory,
        BigDecimal quantity,
        QuantityUnit unit,
        LocalDateTime preparedAt,
        StorageRequirement storageRequirement,
        String handlingNotes,
        String allergenInfo,
        String pickupAddressLine,
        String pickupCity,
        String pickupPostalCode,
        BigDecimal pickupLatitude,
        BigDecimal pickupLongitude,
        LocalDateTime pickupDeadline,
        DonationStatus status,
        LocalDateTime createdAt,
        boolean editable,
        boolean publishable,
        boolean cancellable,
        boolean deadlinePassed) {
}
