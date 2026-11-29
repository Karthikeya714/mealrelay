package com.mealrelay.dto;

/** Response body of the health-check endpoint. */
public record HealthStatus(String status, String application) {
}
