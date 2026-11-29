package com.mealrelay.dto;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.TransportMode;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One pickup assignment as a particular person may see it. Addresses and phone numbers are filled in only for the
 * people who need them: the volunteer (or the recipient collecting) while the pickup is open, the donor for the
 * pickup address, and the recipient for its own address. The {@code can...} flags say which buttons to show; the
 * server still checks every request.
 */
public record PickupView(
        Long id,
        Long reservationId,
        Long donationId,
        String donationTitle,
        AssignmentStatus status,
        TransportMode transportMode,
        boolean open,
        String volunteerName,
        LocalDateTime assignedAt,
        LocalDateTime pickedUpAt,
        LocalDateTime deliveredAt,
        LocalDateTime closedAt,
        String closedByName,
        String closedReason,
        FoodCategory foodCategory,
        BigDecimal quantity,
        QuantityUnit unit,
        StorageRequirement storageRequirement,
        String handlingNotes,
        String allergenInfo,
        LocalDateTime pickupDeadline,
        String donorName,
        String donorPhone,
        String pickupAddressLine,
        String pickupCity,
        String pickupPostalCode,
        String recipientName,
        String recipientPhone,
        String deliveryAddressLine,
        String deliveryCity,
        String deliveryPostalCode,
        BigDecimal deliveredQuantity,
        boolean canMarkPickedUp,
        boolean canMarkFailed,
        boolean canCancel,
        boolean canCreateHandoverCode,
        boolean canConfirmSelfDelivery) {
}
