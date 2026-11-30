package com.mealrelay.entity;

/** Kind of event a notification reports. */
public enum NotificationType {
    DONATION_RESERVED,
    DONATION_CANCELLED,
    PICKUP_ASSIGNED,
    DONATION_PICKED_UP,
    DONATION_DELIVERED,
    DEADLINE_REMINDER,
    DONATION_EXPIRED,
    /** A reservation was released (Phase 7). */
    RESERVATION_RELEASED,
    /** A volunteer assignment was cancelled before the food was collected (Phase 7). */
    PICKUP_CANCELLED,
    /** A pickup or delivery failed (Phase 7). */
    PICKUP_FAILED,
    /** An administrator verified, rejected, suspended or reinstated an organization (Phase 8). */
    ORGANIZATION_STATUS_CHANGED,
    /** Someone filed a complaint; administrators are told (Phase 8). */
    COMPLAINT_FILED,
    /** An administrator moved a complaint forward; the person who filed it is told (Phase 8). */
    COMPLAINT_UPDATED
}
