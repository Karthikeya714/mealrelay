package com.mealrelay.service.notification;

/**
 * A channel could not deliver a notification. A <i>transient</i> failure (a timeout, a server that is briefly down)
 * is tried again later; a <i>permanent</i> one (an address that does not exist) is not.
 */
public class DeliveryException extends Exception {

    private final boolean transientFailure;

    private DeliveryException(String message, Throwable cause, boolean transientFailure) {
        super(message, cause);
        this.transientFailure = transientFailure;
    }

    public static DeliveryException transientFailure(String message, Throwable cause) {
        return new DeliveryException(message, cause, true);
    }

    public static DeliveryException permanentFailure(String message, Throwable cause) {
        return new DeliveryException(message, cause, false);
    }

    public boolean isTransient() {
        return transientFailure;
    }
}
