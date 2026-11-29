package com.mealrelay.entity;

/** Delivery state of a notification (read state is tracked separately by readAt). */
public enum NotificationStatus {
    PENDING,
    DELIVERED,
    FAILED
}
