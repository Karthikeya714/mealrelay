package com.mealrelay.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.QuantityUnit;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class MatchCriteriaTests {

    private static MatchCriteria of(BigDecimal min, BigDecimal max, Integer hours, Integer km, BigDecimal requested,
                                    QuantityUnit unit, int page, int size) {
        return new MatchCriteria(null, min, max, hours, km, requested, unit, null, page, size);
    }

    @Test
    void defaultsAreBestMatchFirstOnTheFirstPage() {
        MatchCriteria criteria = MatchCriteria.defaults();

        assertThat(criteria.sort()).isEqualTo(MatchSort.RECOMMENDED);
        assertThat(criteria.page()).isZero();
        assertThat(criteria.size()).isEqualTo(MatchCriteria.DEFAULT_SIZE);
    }

    @Test
    void nonPositiveNumbersAreDropped() {
        MatchCriteria criteria = of(BigDecimal.ZERO, new BigDecimal("-1"), 0, -5, new BigDecimal("-3"),
                QuantityUnit.KILOGRAM, 0, 10);

        assertThat(criteria.minQuantity()).isNull();
        assertThat(criteria.maxQuantity()).isNull();
        assertThat(criteria.deadlineWithinHours()).isNull();
        assertThat(criteria.maxDistanceKm()).isNull();
        assertThat(criteria.requestedQuantity()).isNull();
        assertThat(criteria.requestedUnit()).isNull();
    }

    @Test
    void hugeNumbersAreCapped() {
        MatchCriteria criteria = of(new BigDecimal("1e20"), null, Integer.MAX_VALUE, Integer.MAX_VALUE, null, null, 0, 10);

        assertThat(criteria.minQuantity()).isEqualByComparingTo("999999999.999");
        assertThat(criteria.deadlineWithinHours()).isEqualTo(24 * 30);
        assertThat(criteria.maxDistanceKm()).isEqualTo(500);
    }

    @Test
    void pageAndSizeAreClamped() {
        assertThat(of(null, null, null, null, null, null, -4, 0).page()).isZero();
        assertThat(of(null, null, null, null, null, null, 0, 0).size()).isEqualTo(MatchCriteria.DEFAULT_SIZE);
        assertThat(of(null, null, null, null, null, null, 0, 10_000).size()).isEqualTo(MatchCriteria.MAX_SIZE);
    }

    @Test
    void validValuesPassThrough() {
        MatchCriteria criteria = of(new BigDecimal("2"), new BigDecimal("9"), 12, 30, new BigDecimal("5"),
                QuantityUnit.PORTION, 2, 20);

        assertThat(criteria.minQuantity()).isEqualByComparingTo("2");
        assertThat(criteria.deadlineWithinHours()).isEqualTo(12);
        assertThat(criteria.maxDistanceKm()).isEqualTo(30);
        assertThat(criteria.requestedUnit()).isEqualTo(QuantityUnit.PORTION);
        assertThat(criteria.page()).isEqualTo(2);
        assertThat(criteria.size()).isEqualTo(20);
    }
}
