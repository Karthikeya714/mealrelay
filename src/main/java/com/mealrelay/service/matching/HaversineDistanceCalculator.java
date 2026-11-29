package com.mealrelay.service.matching;

import java.util.OptionalDouble;
import org.springframework.stereotype.Component;

/**
 * Straight-line (great-circle) distance. Roads are always longer than this, so it is a lower bound
 * on the real travel distance and says nothing about traffic or opening hours.
 */
@Component
public class HaversineDistanceCalculator implements DistanceCalculator {

    private static final double EARTH_RADIUS_KM = 6371.0088;

    @Override
    public OptionalDouble distanceKm(Coordinates from, Coordinates to) {
        if (from == null || to == null) {
            return OptionalDouble.empty();
        }
        double lat1 = Math.toRadians(from.latitude());
        double lat2 = Math.toRadians(to.latitude());
        double dLat = lat2 - lat1;
        double dLon = Math.toRadians(to.longitude() - from.longitude());
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(dLon / 2), 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return OptionalDouble.of(EARTH_RADIUS_KM * c);
    }
}
