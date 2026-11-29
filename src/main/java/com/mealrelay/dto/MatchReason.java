package com.mealrelay.dto;

/** One line of the explanation of a recommendation: what was looked at, what was found, and the points earned. */
public record MatchReason(String factor, String text, double points, double maxPoints) {
}
