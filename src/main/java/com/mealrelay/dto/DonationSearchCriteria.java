package com.mealrelay.dto;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;

/**
 * Filter, sort and page request for a donor's listings. The constructor makes any input safe:
 * blank text becomes null, page is never negative and size is limited.
 */
public record DonationSearchCriteria(DonationStatus status, FoodCategory foodCategory, String text,
                                     DonationSort sort, boolean descending, int page, int size) {

    public static final int DEFAULT_SIZE = 10;
    public static final int MAX_SIZE = 50;
    public static final int MAX_TEXT_LENGTH = 100;

    public DonationSearchCriteria {
        text = text == null || text.isBlank() ? null : truncate(text.trim());
        sort = sort == null ? DonationSort.CREATED : sort;
        page = Math.max(page, 0);
        size = size < 1 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
    }

    /** First page, newest first, default size, no filters. */
    public static DonationSearchCriteria defaults() {
        return new DonationSearchCriteria(null, null, null, DonationSort.CREATED, true, 0, DEFAULT_SIZE);
    }

    private static String truncate(String value) {
        return value.length() > MAX_TEXT_LENGTH ? value.substring(0, MAX_TEXT_LENGTH) : value;
    }
}
