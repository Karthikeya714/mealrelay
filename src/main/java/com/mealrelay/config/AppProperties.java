package com.mealrelay.config;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Application settings.
 *
 * @param timeZone the zone in which donors type and read times (forms send local date and time
 *                 without a zone). Instants are always stored in UTC; this only affects input and display.
 */
@ConfigurationProperties(prefix = "mealrelay")
public record AppProperties(@DefaultValue("UTC") ZoneId timeZone) {
}
