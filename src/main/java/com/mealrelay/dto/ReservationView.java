package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.StorageRequirement;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * A reservation as shown to one authorized person. The exact pickup address is filled in only when the
 * viewer is allowed to see it (the donor, an admin, or the reserving organization while the reservation is
 * active or fulfilled); otherwise those fields are null and {@code addressVisible} is false.
 *
 * @param cancellable true while the reservation is ACTIVE and the donation is still RESERVED
 */
public record ReservationView(
        Long id,
        Long donationId,
        String donationTitle,
        ReservationStatus status,
        String recipientOrganizationName,
        String reservedByName,
        LocalDateTime reservedAt,
        LocalDateTime closedAt,
        String closedByName,
        String closeReason,
        FoodCategory foodCategory,
        BigDecimal quantity,
        QuantityUnit unit,
        StorageRequirement storageRequirement,
        String handlingNotes,
        String allergenInfo,
        LocalDateTime pickupDeadline,
        String donorName,
        String donorPhone,
        String recipientPhone,
        boolean addressVisible,
        String pickupAddressLine,
        String pickupCity,
        String pickupPostalCode,
        boolean cancellable) {
}
