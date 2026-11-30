package com.mealrelay.service.routing;

import com.mealrelay.service.matching.Coordinates;
import java.util.Optional;

/** Used when routing is turned off: no outside service is called and the rough estimate is shown instead. */
public class NoOpRouteEstimator implements RouteEstimator {

    @Override
    public Optional<Route> route(Coordinates from, Coordinates to) {
        return Optional.empty();
    }
}
