package com.mealrelay.dto;

import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.entity.NotificationType;
import java.time.LocalDateTime;

/** One notification as shown in the notification center. */
public record NotificationView(
        Long id,
        NotificationType type,
        String title,
        String message,
        LocalDateTime createdAt,
        boolean read,
        String linkPath,
        NotificationStatus deliveryStatus) {
}
