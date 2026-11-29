package com.mealrelay.service.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class HaversineDistanceCalculatorTests {

    private final HaversineDistanceCalculator calculator = new HaversineDistanceCalculator();

    private static final Coordinates PUNE = new Coordinates(18.5204, 73.8567);
    private static final Coordinates MUMBAI = new Coordinates(19.0760, 72.8777);

    @Test
    void puneToMumbaiIsAboutOneHundredAndTwentyKilometresInAStraightLine() {
        assertThat(calculator.distanceKm(PUNE, MUMBAI).orElseThrow()).isBetween(115.0, 125.0);
    }

    @Test
    void samePointIsZeroAndDistanceIsSymmetric() {
        assertThat(calculator.distanceKm(PUNE, PUNE).orElseThrow()).isZero();
        assertThat(calculator.distanceKm(PUNE, MUMBAI).orElseThrow())
                .isCloseTo(calculator.distanceKm(MUMBAI, PUNE).orElseThrow(), within(1e-9));
    }

    @Test
    void oneDegreeOfLatitudeIsAboutOneHundredAndElevenKilometres() {
        assertThat(calculator.distanceKm(new Coordinates(0, 0), new Coordinates(1, 0)).orElseThrow())
                .isCloseTo(111.19, within(0.1));
    }

    @Test
    void worksAcrossTheDateLine() {
        assertThat(calculator.distanceKm(new Coordinates(0, 179.5), new Coordinates(0, -179.5)).orElseThrow())
                .isCloseTo(111.19, within(0.1));
    }

    @Test
    void missingLocationGivesNoDistance() {
        assertThat(calculator.distanceKm(null, MUMBAI)).isEmpty();
        assertThat(calculator.distanceKm(PUNE, null)).isEmpty();
        assertThat(calculator.distanceKm(null, null)).isEmpty();
    }

    @Test
    void coordinatesNeedBothValues() {
        assertThat(Coordinates.ofNullable(new BigDecimal("1.5"), null)).isNull();
        assertThat(Coordinates.ofNullable(null, new BigDecimal("1.5"))).isNull();
        assertThat(Coordinates.ofNullable(new BigDecimal("1.5"), new BigDecimal("2.5")))
                .isEqualTo(new Coordinates(1.5, 2.5));
    }
}
