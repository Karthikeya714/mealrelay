package com.mealrelay.entity;

/** Login role. ADMIN is never selectable during public registration (enforced in Phase 2). */
public enum Role {
    DONOR,
    RECIPIENT,
    VOLUNTEER,
    ADMIN
}
