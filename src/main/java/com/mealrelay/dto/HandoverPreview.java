package com.mealrelay.dto;

import com.mealrelay.entity.QuantityUnit;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/** What the receiving organization sees after scanning a delivery code, before it confirms the handover. */
public record HandoverPreview(
        Long assignmentId,
        String donationTitle,
        BigDecimal listedQuantity,
        QuantityUnit unit,
        String donorName,
        String volunteerName,
        LocalDateTime pickedUpAt,
        LocalDateTime codeExpiresAt) {
}
