package com.mealrelay.service.geo;

import com.mealrelay.service.matching.Coordinates;
import java.util.Optional;

/**
 * Turns a typed address into a point on the map. Implementations must never throw: when an address cannot be
 * found, or the lookup service is unreachable, the answer is simply empty and the caller carries on without a
 * distance.
 */
public interface Geocoder {

    /**
     * @param addressLine street address (may be vague)
     * @param city        city or town
     * @param postalCode  optional, may be null or blank
     * @return the best match, or empty if none could be found
     */
    Optional<Coordinates> locate(String addressLine, String city, String postalCode);
}
