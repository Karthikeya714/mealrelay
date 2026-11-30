package com.mealrelay.entity;

/** Where a complaint is in its review. RESOLVED and DISMISSED are final. */
public enum ComplaintStatus {
    OPEN("Open"),
    IN_REVIEW("In review"),
    RESOLVED("Resolved"),
    DISMISSED("Dismissed");

    private final String label;

    ComplaintStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public boolean isFinal() {
        return this == RESOLVED || this == DISMISSED;
    }
}
