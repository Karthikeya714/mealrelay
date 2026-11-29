package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import com.mealrelay.config.SchedulingConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * With the jobs switched on, the scheduler really calls {@link ScheduledJobs#runOnce()} and keeps doing so. The
 * context is discarded afterwards ({@code @DirtiesContext}) so its scheduler cannot keep running during other tests.
 */
@SpringBootTest(properties = {
        "mealrelay.scheduling.enabled=true",
        "mealrelay.scheduling.initial-delay=200ms",
        "mealrelay.scheduling.interval=300ms"})
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SchedulerRunsTests {

    @Autowired
    private ApplicationContext context;
    @MockitoSpyBean
    private ScheduledJobs jobs;

    @Test
    void theBackgroundJobIsRegisteredAndRunsRepeatedly() {
        assertThat(context.getBeansOfType(SchedulingConfig.class)).hasSize(1);

        verify(jobs, timeout(15_000).atLeast(3)).runOnce();
    }
}
