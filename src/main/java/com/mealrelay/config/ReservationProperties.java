package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Reservation settings (prefix {@code mealrelay.reservations}).
 *
 * @param maxActivePerOrganization most reservations one recipient organization may hold at the same time.
 *                                 It stops one organization from claiming all the available food.
 */
@ConfigurationProperties(prefix = "mealrelay.reservations")
public record ReservationProperties(@DefaultValue("5") int maxActivePerOrganization) {

    public ReservationProperties {
        if (maxActivePerOrganization < 1) {
            throw new IllegalArgumentException("mealrelay.reservations.max-active-per-organization must be at least 1");
        }
    }
}
