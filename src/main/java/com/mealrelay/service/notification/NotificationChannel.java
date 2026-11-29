package com.mealrelay.service.notification;

/**
 * A way of delivering a notification to a person. The in-app notification center is the only built-in channel
 * ({@link InAppChannel}). To add email or SMS, implement this interface and register it as a Spring bean: the
 * dispatcher uses every channel bean, retries transient failures and records the attempts.
 *
 * <p>A retry delivers to every channel again, so an implementation must be safe to call more than once for the same
 * notification. Use {@link Delivery#notificationId()} as the idempotency key.
 */
public interface NotificationChannel {

    /** Short name for logs. */
    String name();

    /**
     * @throws DeliveryException when the message could not be delivered; say whether it is worth retrying
     */
    void deliver(Delivery delivery) throws DeliveryException;

    /** What a channel needs to deliver one notification. It carries no password and no address data. */
    record Delivery(Long notificationId, Long userId, String type, String title, String message, String linkPath) {
    }
}
