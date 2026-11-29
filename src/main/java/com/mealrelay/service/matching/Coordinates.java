package com.mealrelay.service.matching;

import java.math.BigDecimal;

/** A point on Earth in decimal degrees. */
public record Coordinates(double latitude, double longitude) {

    /** @return the point, or null unless both values are present */
    public static Coordinates ofNullable(BigDecimal latitude, BigDecimal longitude) {
        if (latitude == null || longitude == null) {
            return null;
        }
        return new Coordinates(latitude.doubleValue(), longitude.doubleValue());
    }
}
