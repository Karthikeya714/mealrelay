package com.mealrelay.service.matching;

import java.util.OptionalDouble;

/**
 * How far apart two places are. Matching depends only on this interface, so the straight-line
 * estimate can later be replaced by a real routing service without touching the scoring rules.
 */
public interface DistanceCalculator {

    /**
     * @return the distance in kilometres, or empty if either place is unknown
     */
    OptionalDouble distanceKm(Coordinates from, Coordinates to);
}
