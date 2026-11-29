package com.mealrelay.entity;

/** Lifecycle of a pickup assignment. FAILED and CANCELLED assignments stay as history. */
public enum AssignmentStatus {
    ASSIGNED,
    PICKED_UP,
    DELIVERED,
    FAILED,
    CANCELLED
}
