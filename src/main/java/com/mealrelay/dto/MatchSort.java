package com.mealrelay.dto;

/** Orders a recipient's results. Anything not listed here is rejected, never passed on to a query. */
public enum MatchSort {
    RECOMMENDED("Best match"),
    DEADLINE("Earliest deadline"),
    DISTANCE("Nearest first");

    private final String label;

    MatchSort(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
