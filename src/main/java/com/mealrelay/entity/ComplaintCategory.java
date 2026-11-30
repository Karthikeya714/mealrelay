package com.mealrelay.entity;

/** What a complaint is about. */
public enum ComplaintCategory {
    FOOD_SAFETY("Food safety"),
    NO_SHOW("Someone did not show up"),
    WRONG_QUANTITY("Wrong quantity"),
    BEHAVIOUR("Behaviour"),
    OTHER("Something else");

    private final String label;

    ComplaintCategory(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
