package com.mealrelay.entity;

/** A reservation is ACTIVE until it is cancelled, expires or is fulfilled. */
public enum ReservationStatus {
    ACTIVE,
    CANCELLED,
    EXPIRED,
    FULFILLED
}
