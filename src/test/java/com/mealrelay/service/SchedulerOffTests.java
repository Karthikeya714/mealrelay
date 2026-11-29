package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.config.SchedulingConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/** The test profile switches the background jobs off, so nothing runs behind the other tests' backs. */
@SpringBootTest
@ActiveProfiles("test")
class SchedulerOffTests {

    @Autowired
    private ApplicationContext context;

    @Test
    void noBackgroundJobIsRegisteredInTheTestProfile() {
        assertThat(context.getBeansOfType(SchedulingConfig.class)).isEmpty();
    }
}
