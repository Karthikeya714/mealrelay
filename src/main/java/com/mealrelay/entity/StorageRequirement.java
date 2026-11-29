package com.mealrelay.entity;

/** How the food must be kept until collected. */
public enum StorageRequirement {
    AMBIENT("Room temperature"),
    REFRIGERATED("Refrigerated"),
    FROZEN("Frozen"),
    HOT_HELD("Kept hot");

    private final String label;

    StorageRequirement(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
