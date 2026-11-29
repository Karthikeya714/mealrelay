package com.mealrelay.entity;

/** Broad category of surplus food. */
public enum FoodCategory {
    COOKED_MEALS("Cooked meals"),
    BAKERY("Bakery"),
    FRUIT_AND_VEGETABLES("Fruit and vegetables"),
    DAIRY("Dairy"),
    PACKAGED("Packaged food"),
    BEVERAGES("Beverages"),
    OTHER("Other");

    private final String label;

    FoodCategory(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
