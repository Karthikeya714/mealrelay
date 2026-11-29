package com.mealrelay.entity;

/** Unit in which a donation quantity is measured. */
public enum QuantityUnit {
    KILOGRAM("kg"),
    LITRE("litres"),
    PORTION("portions"),
    ITEM("items");

    private final String label;

    QuantityUnit(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
