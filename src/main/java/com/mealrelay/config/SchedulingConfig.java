package com.mealrelay.config;

import com.mealrelay.service.ScheduledJobs;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Runs {@link ScheduledJobs} repeatedly in the background. The wait is counted from the end of one run to the start of
 * the next, so runs never overlap on one server. Switch it off with {@code mealrelay.scheduling.enabled=false}.
 * Nothing is remembered in memory between runs: the work is found in the database each time, so a restart simply
 * continues and several servers can run it together.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "mealrelay.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig implements SchedulingConfigurer {

    private final ScheduledJobs jobs;
    private final SchedulingProperties properties;

    public SchedulingConfig(ScheduledJobs jobs, SchedulingProperties properties) {
        this.jobs = jobs;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(jobs::runOnce, properties.interval(), properties.initialDelay()));
    }
}
