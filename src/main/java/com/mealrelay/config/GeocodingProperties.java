package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Address lookup settings (prefix {@code mealrelay.geocoding}). Addresses typed by users are turned into
 * coordinates by an OpenStreetMap Nominatim server so distances can be estimated.
 *
 * @param enabled        false turns lookups off: addresses are still saved, but no distances are calculated
 * @param baseUrl        the Nominatim server. The public one has a usage policy (about one request per second,
 *                       an identifying user agent); a self-hosted server can be used instead
 * @param userAgent      identifies this application to the server. Set a real contact in production
 * @param countryCodes   optional comma-separated ISO country codes (for example {@code in}) that narrow results
 * @param timeoutSeconds how long one lookup may take before it is abandoned
 */
@ConfigurationProperties(prefix = "mealrelay.geocoding")
public record GeocodingProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("https://nominatim.openstreetmap.org") String baseUrl,
        @DefaultValue("MealRelay/1.0 (food surplus rescue platform)") String userAgent,
        @DefaultValue("") String countryCodes,
        @DefaultValue("4") int timeoutSeconds) {

    public GeocodingProperties {
        if (timeoutSeconds < 1 || timeoutSeconds > 30) {
            throw new IllegalArgumentException("mealrelay.geocoding.timeout-seconds must be between 1 and 30");
        }
    }
}
