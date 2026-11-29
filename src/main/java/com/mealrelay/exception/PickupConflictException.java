package com.mealrelay.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A pickup or delivery request could not be carried out because of the current state of the task. The message
 * is written for the person who sees it; {@link #getReason()} lets callers and tests tell the cases apart.
 */
@ResponseStatus(HttpStatus.CONFLICT)
public class PickupConflictException extends RuntimeException {

    /** Why the request was refused. */
    public enum Reason {
        /** Another volunteer (or the recipient) already holds this pickup. */
        ALREADY_TAKEN,
        /** The reservation or donation is no longer in a state where it can be collected. */
        NOT_AVAILABLE,
        /** The pickup deadline has passed. */
        DEADLINE_PASSED,
        /** The volunteer already holds the maximum number of active pickups. */
        LIMIT_REACHED,
        /** The assignment is not in a state that allows this move. */
        INVALID_STATE,
        /** The assignment is already closed. */
        ALREADY_CLOSED,
        /** A reason is missing or too long. */
        INVALID_REASON,
        /** The delivered quantity is missing or not allowed. */
        INVALID_QUANTITY,
        /** The handover code does not exist, was replaced, or does not belong to this organization. */
        TOKEN_INVALID,
        /** The handover code has expired. */
        TOKEN_EXPIRED,
        /** The handover code was already used. */
        TOKEN_USED
    }

    private final Reason reason;

    public PickupConflictException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
