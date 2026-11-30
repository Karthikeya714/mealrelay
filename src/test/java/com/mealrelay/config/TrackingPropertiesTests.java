package com.mealrelay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** The tracking settings: sensible defaults, and nonsense values stop the application at start-up. */
class TrackingPropertiesTests {

    private TrackingProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("mealrelay.tracking", TrackingProperties.class);
    }

    @Test
    void defaultsAreTheDocumentedOnes() {
        TrackingProperties p = bind(Map.of());
        assertThat(p.routingEnabled()).isTrue();
        assertThat(p.routingBaseUrl()).isEqualTo("https://router.project-osrm.org");
        assertThat(p.minUpdateSeconds()).isEqualTo(5);
        assertThat(p.liveSeconds()).isEqualTo(120);
        assertThat(p.retentionMinutes()).isEqualTo(120);
        assertThat(p.etaCacheSeconds()).isEqualTo(30);
        assertThat(p.fallbackSpeedKmh()).isEqualTo(25);
        assertThat(p.detourFactor()).isEqualTo(1.4);
    }

    @Test
    void valuesCanBeChanged() {
        TrackingProperties p = bind(Map.of("mealrelay.tracking.routing-enabled", "false", "mealrelay.tracking.live-seconds", "300",
                "mealrelay.tracking.fallback-speed-kmh", "40"));
        assertThat(p.routingEnabled()).isFalse();
        assertThat(p.liveSeconds()).isEqualTo(300);
        assertThat(p.fallbackSpeedKmh()).isEqualTo(40);
    }

    @Test
    void nonsenseValuesAreRejected() {
        for (Map<String, String> bad : java.util.List.of(
                Map.of("mealrelay.tracking.routing-timeout-seconds", "0"),
                Map.of("mealrelay.tracking.routing-timeout-seconds", "31"),
                Map.of("mealrelay.tracking.min-update-seconds", "0"),
                Map.of("mealrelay.tracking.live-seconds", "3"),            // shorter than the update interval
                Map.of("mealrelay.tracking.retention-minutes", "0"),
                Map.of("mealrelay.tracking.eta-cache-seconds", "0"),
                Map.of("mealrelay.tracking.fallback-speed-kmh", "0"),
                Map.of("mealrelay.tracking.fallback-speed-kmh", "500"),
                Map.of("mealrelay.tracking.detour-factor", "0.5"),
                Map.of("mealrelay.tracking.detour-factor", "9"))) {
            assertThatThrownBy(() -> bind(bad)).as(bad.toString()).hasRootCauseInstanceOf(IllegalArgumentException.class);
        }
    }
}
