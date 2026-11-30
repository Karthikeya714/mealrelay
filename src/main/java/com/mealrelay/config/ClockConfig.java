package com.mealrelay.config;

import com.mealrelay.service.matching.MatchingProperties;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** One injectable clock so time-based rules can be tested deterministically, plus app settings. */
@Configuration
@EnableConfigurationProperties({AppProperties.class, MatchingProperties.class, ReservationProperties.class,
        GeocodingProperties.class, PickupProperties.class, SchedulingProperties.class,
        TrackingProperties.class, AccountSecurityProperties.class, MailProperties.class})
public class ClockConfig {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
