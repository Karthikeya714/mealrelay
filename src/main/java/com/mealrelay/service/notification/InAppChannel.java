package com.mealrelay.service.notification;

import org.springframework.stereotype.Component;

/**
 * The in-app notification center. The notification row itself is what the person sees, so there is nothing more
 * to send: this channel always succeeds and exists so the delivery bookkeeping works the same for every channel.
 */
@Component
public class InAppChannel implements NotificationChannel {

    @Override
    public String name() {
        return "in-app";
    }

    @Override
    public void deliver(Delivery delivery) {
        // visible in the notification center as soon as the row exists
    }
}
