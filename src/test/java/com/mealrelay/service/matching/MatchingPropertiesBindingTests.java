package com.mealrelay.service.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/** The documented settings really bind: defaults, application-style names and environment-style names. */
class MatchingPropertiesBindingTests {

    private static MatchingProperties bind(Binder binder) {
        return binder.bindOrCreate("mealrelay.matching", MatchingProperties.class);
    }

    @Test
    void unsetValuesFallBackToTheDocumentedDefaults() {
        MatchingProperties p = bind(new Binder(new MapConfigurationPropertySource(Map.of())));

        assertThat(p.weights().distance()).isEqualTo(30);
        assertThat(p.weights().quantity()).isEqualTo(20);
        assertThat(p.weights().urgency()).isEqualTo(25);
        assertThat(p.weights().category()).isEqualTo(15);
        assertThat(p.weights().storage()).isEqualTo(10);
        assertThat(p.defaultMaxDistanceKm()).isEqualTo(25);
        assertThat(p.averageSpeedKmh()).isEqualTo(30);
        assertThat(p.pickupBufferMinutes()).isEqualTo(30);
        assertThat(p.urgencyWindowHours()).isEqualTo(6);
        assertThat(p.maxCandidates()).isEqualTo(500);
    }

    @Test
    void applicationStyleNamesOverrideTheDefaults() {
        MatchingProperties p = bind(new Binder(new MapConfigurationPropertySource(Map.of(
                "mealrelay.matching.weights.distance", "40",
                "mealrelay.matching.default-max-distance-km", "10",
                "mealrelay.matching.urgency-window-hours", "3"))));

        assertThat(p.weights().distance()).isEqualTo(40);
        assertThat(p.weights().quantity()).isEqualTo(20);
        assertThat(p.defaultMaxDistanceKm()).isEqualTo(10);
        assertThat(p.urgencyWindowHours()).isEqualTo(3);
    }

    @Test
    void environmentVariableNamesOverrideTheDefaults() {
        SystemEnvironmentPropertySource environment = new SystemEnvironmentPropertySource("systemEnvironment", Map.of(
                "MEALRELAY_MATCHING_WEIGHTS_DISTANCE", "40",
                "MEALRELAY_MATCHING_PICKUP_BUFFER_MINUTES", "45"));

        MatchingProperties p = bind(new Binder(ConfigurationPropertySources.from(environment)));

        assertThat(p.weights().distance()).isEqualTo(40);
        assertThat(p.pickupBufferMinutes()).isEqualTo(45);
    }

    @Test
    void invalidSettingsAreRefusedAtStartup() {
        Binder negative = new Binder(new MapConfigurationPropertySource(Map.of(
                "mealrelay.matching.weights.distance", "-1")));
        Binder zeroSpeed = new Binder(new MapConfigurationPropertySource(Map.of(
                "mealrelay.matching.average-speed-kmh", "0")));

        assertThatThrownBy(() -> bind(negative)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> bind(zeroSpeed)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }
}
