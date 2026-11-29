package com.mealrelay.entity;

/**
 * Listing lifecycle. Which moves between states are allowed is defined in one place:
 * {@code DonationTransitions} in the service package.
 */
public enum DonationStatus {
    DRAFT("Draft"),
    AVAILABLE("Available"),
    RESERVED("Reserved"),
    PICKED_UP("Picked up"),
    COMPLETED("Completed"),
    EXPIRED("Expired"),
    CANCELLED("Cancelled"),
    REJECTED("Rejected");

    private final String label;

    DonationStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
