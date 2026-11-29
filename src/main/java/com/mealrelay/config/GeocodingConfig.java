package com.mealrelay.config;

import com.mealrelay.service.geo.Geocoder;
import com.mealrelay.service.geo.NoOpGeocoder;
import com.mealrelay.service.geo.NominatimGeocoder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GeocodingConfig {

    @Bean
    Geocoder geocoder(GeocodingProperties properties) {
        return properties.enabled() ? new NominatimGeocoder(properties) : new NoOpGeocoder();
    }
}
