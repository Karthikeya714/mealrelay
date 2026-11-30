package com.mealrelay.service;

import com.mealrelay.service.notification.NotificationDispatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * One pass of the background work: expire overdue donations, send reminders, deliver notifications, delete stale volunteer positions. The steps are
 * independent, so a failure in one is logged and the others still run. Which servers run this, and how often, is
 * decided in {@code SchedulingConfig}.
 */
@Component
public class ScheduledJobs {

    private static final Logger log = LoggerFactory.getLogger(ScheduledJobs.class);

    private final ExpiryService expiry;
    private final ReminderService reminders;
    private final NotificationDispatcher dispatcher;
    private final TrackingService tracking;

    public ScheduledJobs(ExpiryService expiry, ReminderService reminders, NotificationDispatcher dispatcher,
                         TrackingService tracking) {
        this.tracking = tracking;
        this.expiry = expiry;
        this.reminders = reminders;
        this.dispatcher = dispatcher;
    }

    public void runOnce() {
        try {
            expiry.expireOverdue();
        } catch (RuntimeException e) {
            log.error("Expiry step failed", e);
        }
        try {
            reminders.sendDueReminders();
        } catch (RuntimeException e) {
            log.error("Reminder step failed", e);
        }
        try {
            dispatcher.dispatchDue();
        } catch (RuntimeException e) {
            log.error("Notification delivery step failed", e);
        }
        try {
            tracking.purgeStale();
        } catch (RuntimeException e) {
            log.error("Location cleanup step failed", e);
        }
    }
}
