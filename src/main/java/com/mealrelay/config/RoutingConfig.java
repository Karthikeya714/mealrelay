package com.mealrelay.config;

import com.mealrelay.service.routing.NoOpRouteEstimator;
import com.mealrelay.service.routing.OsrmRouteEstimator;
import com.mealrelay.service.routing.RouteEstimator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RoutingConfig {

    @Bean
    RouteEstimator routeEstimator(TrackingProperties properties) {
        return properties.routingEnabled() ? new OsrmRouteEstimator(properties) : new NoOpRouteEstimator();
    }
}
