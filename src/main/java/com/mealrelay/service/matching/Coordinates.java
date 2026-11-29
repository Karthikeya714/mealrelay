package com.mealrelay.service.matching;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** A point on Earth in decimal degrees. */
public record Coordinates(double latitude, double longitude) {

    /** Latitude rounded to the 6 decimal places the database stores (about 10 cm). */
    public BigDecimal latitudeDecimal() {
        return BigDecimal.valueOf(latitude).setScale(6, RoundingMode.HALF_UP);
    }

    /** Longitude rounded to the 6 decimal places the database stores. */
    public BigDecimal longitudeDecimal() {
        return BigDecimal.valueOf(longitude).setScale(6, RoundingMode.HALF_UP);
    }

    /** @return the point, or null unless both values are present */
    public static Coordinates ofNullable(BigDecimal latitude, BigDecimal longitude) {
        if (latitude == null || longitude == null) {
            return null;
        }
        return new Coordinates(latitude.doubleValue(), longitude.doubleValue());
    }
}
