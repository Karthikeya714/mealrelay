package com.mealrelay.service.matching;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Tunable settings of the matching algorithm (prefix {@code mealrelay.matching}). The meaning of each
 * value is documented in docs/matching.md. Defaults are used for anything not configured.
 *
 * @param weights               relative importance of each factor; only their proportions matter
 * @param defaultMaxDistanceKm  travel limit used for scoring when the recipient has not set its own
 * @param averageSpeedKmh       assumed average travel speed for the "can it be reached in time" check
 * @param pickupBufferMinutes   time reserved for loading and handover on top of travel time
 * @param urgencyWindowHours    donations closing within this many hours get the full urgency score
 * @param maxCandidates         most donations examined per request (bounds memory and time)
 */
@ConfigurationProperties(prefix = "mealrelay.matching")
public record MatchingProperties(
        @DefaultValue Weights weights,
        @DefaultValue("25") int defaultMaxDistanceKm,
        @DefaultValue("30") int averageSpeedKmh,
        @DefaultValue("30") int pickupBufferMinutes,
        @DefaultValue("6") int urgencyWindowHours,
        @DefaultValue("500") int maxCandidates) {

    public MatchingProperties {
        if (defaultMaxDistanceKm < 1 || averageSpeedKmh < 1 || urgencyWindowHours < 1 || maxCandidates < 1
                || pickupBufferMinutes < 0) {
            throw new IllegalArgumentException("mealrelay.matching values must be positive");
        }
    }

    /** Relative weights of the five factors. */
    public record Weights(
            @DefaultValue("30") double distance,
            @DefaultValue("20") double quantity,
            @DefaultValue("25") double urgency,
            @DefaultValue("15") double category,
            @DefaultValue("10") double storage) {

        public Weights {
            if (distance < 0 || quantity < 0 || urgency < 0 || category < 0 || storage < 0) {
                throw new IllegalArgumentException("mealrelay.matching.weights must not be negative");
            }
            if (distance + quantity + urgency + category + storage <= 0) {
                throw new IllegalArgumentException("mealrelay.matching.weights must not all be zero");
            }
        }

        public double total() {
            return distance + quantity + urgency + category + storage;
        }
    }
}
