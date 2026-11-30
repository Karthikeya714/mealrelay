package com.mealrelay.service.routing;

import com.mealrelay.service.matching.Coordinates;
import java.util.Optional;

/** Road distance and driving time between two points, from a routing service. Never throws; empty if unavailable. */
public interface RouteEstimator {

    /** @param distanceKm road distance; @param durationSeconds driving time without live traffic */
    record Route(double distanceKm, double durationSeconds) {
    }

    Optional<Route> route(Coordinates from, Coordinates to);
}
