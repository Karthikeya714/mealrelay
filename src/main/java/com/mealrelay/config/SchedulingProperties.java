package com.mealrelay.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings for the background jobs (prefix {@code mealrelay.scheduling}): expiring overdue donations, sending
 * deadline reminders and delivering notifications. Durations accept values such as {@code 60s}, {@code 30m} or
 * {@code PT1H}.
 *
 * @param enabled            false turns the background jobs off (tests do this; the services can still be called)
 * @param interval           pause between the end of one run and the start of the next
 * @param initialDelay       wait after the application starts before the first run
 * @param batchSize          how many donations or notifications one step handles per round
 * @param reminderLead       how long before the pickup deadline reserved food gets a reminder
 * @param maxDeliveryAttempts tries per notification before it is marked FAILED
 * @param retryBaseDelay     wait before the second try; it doubles with every failed try (up to {@code retryMaxDelay})
 * @param retryMaxDelay      the longest wait between tries
 */
@ConfigurationProperties(prefix = "mealrelay.scheduling")
public record SchedulingProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("60s") Duration interval,
        @DefaultValue("15s") Duration initialDelay,
        @DefaultValue("100") int batchSize,
        @DefaultValue("1h") Duration reminderLead,
        @DefaultValue("5") int maxDeliveryAttempts,
        @DefaultValue("30s") Duration retryBaseDelay,
        @DefaultValue("1h") Duration retryMaxDelay) {

    public SchedulingProperties {
        if (interval.isNegative() || interval.isZero()) {
            throw new IllegalArgumentException("mealrelay.scheduling.interval must be positive");
        }
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException("mealrelay.scheduling.initial-delay must not be negative");
        }
        if (batchSize < 1 || batchSize > 10_000) {
            throw new IllegalArgumentException("mealrelay.scheduling.batch-size must be between 1 and 10000");
        }
        if (reminderLead.isNegative() || reminderLead.isZero()) {
            throw new IllegalArgumentException("mealrelay.scheduling.reminder-lead must be positive");
        }
        if (maxDeliveryAttempts < 1 || maxDeliveryAttempts > 50) {
            throw new IllegalArgumentException("mealrelay.scheduling.max-delivery-attempts must be between 1 and 50");
        }
        if (retryBaseDelay.isNegative() || retryBaseDelay.isZero() || retryMaxDelay.compareTo(retryBaseDelay) < 0) {
            throw new IllegalArgumentException(
                    "mealrelay.scheduling.retry-base-delay must be positive and not longer than retry-max-delay");
        }
    }
}
