package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Live tracking and arrival-time settings (prefix {@code mealrelay.tracking}).
 *
 * @param routingEnabled         false never calls a routing server: only the rough estimate is shown
 * @param routingBaseUrl         an OSRM server. The public demo server is for light use only; a self-hosted one can be used
 * @param userAgent              identifies this application to the routing server
 * @param routingTimeoutSeconds  how long one route request may take before the rough estimate is used instead
 * @param minUpdateSeconds       a volunteer's position is stored at most this often (extra updates are ignored)
 * @param liveSeconds            a position older than this is shown as "last seen", never as live, and gets no arrival time
 * @param retentionMinutes       a leftover position older than this is deleted by the scheduler
 * @param etaCacheSeconds        a road route is reused for this long per pickup, so polling never floods the routing server
 * @param fallbackSpeedKmh       average speed for the rough estimate
 * @param detourFactor           the straight line is multiplied by this for the rough estimate, because roads are longer
 */
@ConfigurationProperties(prefix = "mealrelay.tracking")
public record TrackingProperties(
        @DefaultValue("true") boolean routingEnabled,
        @DefaultValue("https://router.project-osrm.org") String routingBaseUrl,
        @DefaultValue("MealRelay/1.0 (food surplus rescue platform)") String userAgent,
        @DefaultValue("4") int routingTimeoutSeconds,
        @DefaultValue("5") int minUpdateSeconds,
        @DefaultValue("120") int liveSeconds,
        @DefaultValue("120") int retentionMinutes,
        @DefaultValue("30") int etaCacheSeconds,
        @DefaultValue("25") double fallbackSpeedKmh,
        @DefaultValue("1.4") double detourFactor) {

    public TrackingProperties {
        if (routingTimeoutSeconds < 1 || routingTimeoutSeconds > 30) {
            throw new IllegalArgumentException("mealrelay.tracking.routing-timeout-seconds must be between 1 and 30");
        }
        if (minUpdateSeconds < 1 || liveSeconds < minUpdateSeconds || retentionMinutes < 1 || etaCacheSeconds < 1) {
            throw new IllegalArgumentException("mealrelay.tracking time settings are inconsistent");
        }
        if (fallbackSpeedKmh <= 0 || fallbackSpeedKmh > 200 || detourFactor < 1 || detourFactor > 5) {
            throw new IllegalArgumentException("mealrelay.tracking speed settings are out of range");
        }
    }
}
