package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A reservation request or release could not be carried out because of the current state of the donation
 * or reservation. The message is written for the person who sees it; {@link #getReason()} lets callers
 * and tests tell the cases apart.
 */
@ResponseStatus(HttpStatus.CONFLICT)
public class ReservationConflictException extends RuntimeException {

    /** Why the request was refused. */
    public enum Reason {
        /** Another organization holds the active reservation. */
        ALREADY_RESERVED,
        /** The donation is no longer open for reservation (cancelled, expired, picked up and so on). */
        NO_LONGER_AVAILABLE,
        /** The pickup deadline has passed. */
        DEADLINE_PASSED,
        /** The donor changed the donation while the reservation was being made. */
        CHANGED,
        /** This organization already holds the maximum number of active reservations. */
        LIMIT_REACHED,
        /** The donation does not suit this recipient (equipment, distance, time to reach it). */
        NOT_ELIGIBLE,
        /** The reservation is already closed. */
        ALREADY_CLOSED,
        /** A volunteer pickup has already been arranged, so the reservation cannot be released here. */
        PICKUP_ARRANGED,
        /** The donation is not in the reserved state, so there is nothing to release. */
        NOT_RESERVED,
        /** A reason is missing or too long. */
        INVALID_REASON
    }

    private final Reason reason;

    public ReservationConflictException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
