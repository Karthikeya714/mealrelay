package com.mealrelay.service.geo;

import com.mealrelay.service.matching.Coordinates;
import java.util.Optional;

/** Used when geocoding is switched off: nothing is looked up and no address leaves the application. */
public class NoOpGeocoder implements Geocoder {

    @Override
    public Optional<Coordinates> locate(String addressLine, String city, String postalCode) {
        return Optional.empty();
    }
}
