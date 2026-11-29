package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import java.math.BigDecimal;

/**
 * Filters, sort and paging for a recipient's donation results. The constructor makes any input safe:
 * non-positive numbers are dropped, page is never negative and size is limited.
 *
 * @param minQuantity         only donations with at least this quantity (in the donation's own unit)
 * @param maxQuantity         only donations with at most this quantity
 * @param deadlineWithinHours only donations whose pickup deadline is within this many hours
 * @param maxDistanceKm       only donations at most this far away; donations with unknown distance are left out
 * @param requestedQuantity   the amount the recipient wants; used for ranking only, never as a filter
 * @param requestedUnit       the unit of {@code requestedQuantity}
 */
public record MatchCriteria(FoodCategory category, BigDecimal minQuantity, BigDecimal maxQuantity,
                            Integer deadlineWithinHours, Integer maxDistanceKm, BigDecimal requestedQuantity,
                            QuantityUnit requestedUnit, MatchSort sort, int page, int size) {

    public static final int DEFAULT_SIZE = 10;
    public static final int MAX_SIZE = 50;
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");
    private static final int MAX_HOURS = 24 * 30;
    private static final int MAX_DISTANCE_KM = 500;

    public MatchCriteria {
        minQuantity = positiveOrNull(minQuantity);
        maxQuantity = positiveOrNull(maxQuantity);
        requestedQuantity = positiveOrNull(requestedQuantity);
        if (requestedQuantity == null) {
            requestedUnit = null;
        }
        deadlineWithinHours = limitOrNull(deadlineWithinHours, MAX_HOURS);
        maxDistanceKm = limitOrNull(maxDistanceKm, MAX_DISTANCE_KM);
        sort = sort == null ? MatchSort.RECOMMENDED : sort;
        page = Math.max(page, 0);
        size = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    /** First page, best match first, no filters. */
    public static MatchCriteria defaults() {
        return top(DEFAULT_SIZE);
    }

    /** The first {@code size} best matches, used on the home page. */
    public static MatchCriteria top(int size) {
        return new MatchCriteria(null, null, null, null, null, null, null, MatchSort.RECOMMENDED, 0, size);
    }

    private static BigDecimal positiveOrNull(BigDecimal value) {
        if (value == null || value.signum() <= 0) {
            return null;
        }
        return value.compareTo(MAX_QUANTITY) > 0 ? MAX_QUANTITY : value;
    }

    private static Integer limitOrNull(Integer value, int max) {
        if (value == null || value < 1) {
            return null;
        }
        return Math.min(value, max);
    }
}
