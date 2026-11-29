package com.mealrelay.controller;

import com.mealrelay.dto.HealthStatus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Liveness check only: it reports that the application is running.
 * It deliberately does not touch the database, so it stays cheap and public.
 */
@RestController
public class HealthController {

    private final String applicationName;

    public HealthController(@Value("${spring.application.name}") String applicationName) {
        this.applicationName = applicationName;
    }

    @GetMapping("/health")
    public HealthStatus health() {
        return new HealthStatus("UP", applicationName);
    }
}
