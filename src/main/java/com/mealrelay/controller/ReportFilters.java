package com.mealrelay.controller;

import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.exception.InvalidFilterException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;

/**
 * Reads report filters from a request. Anything that cannot be understood becomes an {@link InvalidFilterException}
 * with a message the page can show, instead of a server error. A person's own pages use only the dates, the status
 * and the city; the participant fields are ignored there (the service decides who the person is).
 */
final class ReportFilters {

    private ReportFilters() {
    }

    static Filter parse(Map<String, String> params) {
        return new Filter(date(params, "from"), date(params, "to"), status(params), text(params, "city"),
                null, null, null, text(params, "donor"), text(params, "recipient"), text(params, "volunteer"), unit(params));
    }

    private static String text(Map<String, String> params, String key) {
        String value = params.get(key);
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static LocalDate date(Map<String, String> params, String key) {
        String value = text(params, key);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new InvalidFilterException("Dates must look like 2026-11-30.");
        }
    }

    private static DonationStatus status(Map<String, String> params) {
        String value = text(params, "status");
        if (value == null) {
            return null;
        }
        try {
            return DonationStatus.valueOf(value.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidFilterException("Unknown status.");
        }
    }

    private static QuantityUnit unit(Map<String, String> params) {
        String value = text(params, "unit");
        if (value == null) {
            return QuantityUnit.KILOGRAM;
        }
        try {
            return QuantityUnit.valueOf(value.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidFilterException("Unknown unit.");
        }
    }

    /**
     * A link prefix for page buttons: the path and the non-blank filters, URL-encoded, ending in "?" or "&" so a page
     * number can be appended.
     */
    static String pagerBase(String path, Map<String, String> params) {
        org.springframework.web.util.UriComponentsBuilder builder = org.springframework.web.util.UriComponentsBuilder.fromPath(path);
        params.forEach((key, value) -> {
            if (!"page".equals(key) && value != null && !value.isBlank()) {
                builder.queryParam(key, value);
            }
        });
        String link = builder.encode().build().toUriString();
        return link + (link.contains("?") ? "&page=" : "?page=");
    }

    /** The page number from a request, never negative and never an error. */
    static int page(Map<String, String> params) {
        try {
            return Math.max(Integer.parseInt(params.getOrDefault("page", "0")), 0);
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
