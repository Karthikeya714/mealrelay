package com.mealrelay.dto;

/** The only fields a donor may sort by. A whitelist keeps request parameters out of the query. */
public enum DonationSort {
    CREATED("createdAt", "Date created"),
    DEADLINE("pickupDeadline", "Pickup deadline"),
    TITLE("title", "Title"),
    STATUS("status", "Status");

    private final String property;
    private final String label;

    DonationSort(String property, String label) {
        this.property = property;
        this.label = label;
    }

    public String getProperty() {
        return property;
    }

    public String getLabel() {
        return label;
    }
}
