package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.service.notification.NotificationDispatcher;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** The background jobs without a database: failure isolation and the settings. See also SchedulerWiringTests. */
class SchedulerTests {

    @Test
    void aFailingStepDoesNotStopTheOtherSteps() {
        ExpiryService expiry = mock(ExpiryService.class);
        ReminderService reminders = mock(ReminderService.class);
        NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
        doThrow(new IllegalStateException("database down")).when(expiry).expireOverdue();
        doThrow(new IllegalStateException("also down")).when(reminders).sendDueReminders();

        new ScheduledJobs(expiry, reminders, dispatcher, mock(TrackingService.class)).runOnce();

        verify(expiry).expireOverdue();
        verify(reminders).sendDueReminders();
        verify(dispatcher).dispatchDue();
    }

    @Test
    void allThreeStepsRunInOrderOnEveryPass() {
        ExpiryService expiry = mock(ExpiryService.class);
        ReminderService reminders = mock(ReminderService.class);
        NotificationDispatcher dispatcher = mock(NotificationDispatcher.class);
        ScheduledJobs jobs = new ScheduledJobs(expiry, reminders, dispatcher, mock(TrackingService.class));

        jobs.runOnce();
        jobs.runOnce();

        var inOrder = org.mockito.Mockito.inOrder(expiry, reminders, dispatcher);
        inOrder.verify(expiry).expireOverdue();
        inOrder.verify(reminders).sendDueReminders();
        inOrder.verify(dispatcher).dispatchDue();
        verify(expiry, org.mockito.Mockito.times(2)).expireOverdue();
    }

    @Nested
    class Settings {

        private SchedulingProperties bind(Map<String, String> values) {
            return new Binder(new MapConfigurationPropertySource(values)).bindOrCreate("mealrelay.scheduling", SchedulingProperties.class);
        }

        @Test
        void theDefaultsAreSensible() {
            SchedulingProperties p = bind(Map.of());

            assertThat(p.enabled()).isTrue();
            assertThat(p.interval()).isEqualTo(Duration.ofSeconds(60));
            assertThat(p.initialDelay()).isEqualTo(Duration.ofSeconds(15));
            assertThat(p.batchSize()).isEqualTo(100);
            assertThat(p.reminderLead()).isEqualTo(Duration.ofHours(1));
            assertThat(p.maxDeliveryAttempts()).isEqualTo(5);
            assertThat(p.retryBaseDelay()).isEqualTo(Duration.ofSeconds(30));
            assertThat(p.retryMaxDelay()).isEqualTo(Duration.ofHours(1));
        }

        @Test
        void valuesCanBeOverriddenInFriendlyUnits() {
            SchedulingProperties p = bind(Map.of("mealrelay.scheduling.interval", "2m",
                    "mealrelay.scheduling.reminder-lead", "90m", "mealrelay.scheduling.max-delivery-attempts", "8",
                    "mealrelay.scheduling.enabled", "false"));

            assertThat(p.interval()).isEqualTo(Duration.ofMinutes(2));
            assertThat(p.reminderLead()).isEqualTo(Duration.ofMinutes(90));
            assertThat(p.maxDeliveryAttempts()).isEqualTo(8);
            assertThat(p.enabled()).isFalse();
        }

        @Test
        void nonsenseIsRejectedAtStartup() {
            for (Map<String, String> bad : java.util.List.of(
                    Map.of("mealrelay.scheduling.interval", "0s"),
                    Map.of("mealrelay.scheduling.batch-size", "0"),
                    Map.of("mealrelay.scheduling.reminder-lead", "0s"),
                    Map.of("mealrelay.scheduling.max-delivery-attempts", "0"),
                    Map.of("mealrelay.scheduling.retry-base-delay", "2h", "mealrelay.scheduling.retry-max-delay", "1h"))) {
                assertThatThrownBy(() -> bind(bad)).as(bad.toString()).isInstanceOf(Exception.class);
            }
        }
    }
}
