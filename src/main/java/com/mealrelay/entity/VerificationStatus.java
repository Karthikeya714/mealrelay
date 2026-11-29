package com.mealrelay.entity;

/** Admin verification state of an organization. Only VERIFIED recipients may reserve food. */
public enum VerificationStatus {
    PENDING,
    VERIFIED,
    REJECTED,
    SUSPENDED
}
