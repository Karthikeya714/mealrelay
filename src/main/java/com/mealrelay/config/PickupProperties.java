package com.mealrelay.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Volunteer pickup and handover settings (prefix {@code mealrelay.pickups}).
 *
 * @param maxActivePerVolunteer  most pickups one volunteer may hold at the same time, so one person cannot
 *                               hoard every task
 * @param handoverCodeMinutes    how long a delivery QR code stays valid after it is created
 * @param publicBaseUrl          the address recipients' phones open when they scan the QR code, for example
 *                               {@code https://mealrelay.example}. If empty, the address of the request that
 *                               created the code is used
 */
@ConfigurationProperties(prefix = "mealrelay.pickups")
public record PickupProperties(
        @DefaultValue("3") int maxActivePerVolunteer,
        @DefaultValue("30") int handoverCodeMinutes,
        @DefaultValue("") String publicBaseUrl) {

    public PickupProperties {
        if (maxActivePerVolunteer < 1) {
            throw new IllegalArgumentException("mealrelay.pickups.max-active-per-volunteer must be at least 1");
        }
        if (handoverCodeMinutes < 1 || handoverCodeMinutes > 24 * 60) {
            throw new IllegalArgumentException("mealrelay.pickups.handover-code-minutes must be between 1 and 1440");
        }
    }
}
