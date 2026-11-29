package com.mealrelay.entity;

/** Kind of event a notification reports. */
public enum NotificationType {
    DONATION_RESERVED,
    DONATION_CANCELLED,
    PICKUP_ASSIGNED,
    DONATION_PICKED_UP,
    DONATION_DELIVERED,
    DEADLINE_REMINDER,
    DONATION_EXPIRED
}
