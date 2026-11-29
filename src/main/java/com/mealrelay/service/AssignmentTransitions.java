package com.mealrelay.service;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The single source of truth for pickup assignment lifecycle rules.
 *
 * <pre>
 * ASSIGNED   -> PICKED_UP, FAILED, CANCELLED
 * PICKED_UP  -> DELIVERED, FAILED
 * DELIVERED, FAILED, CANCELLED -> (final)
 * </pre>
 *
 * An assignment can be cancelled only before the food has been picked up. Once the food is on the road the only
 * ways out are delivery or failure, so food is never "un-collected" on paper.
 */
public final class AssignmentTransitions {

    private static final Map<AssignmentStatus, Set<AssignmentStatus>> ALLOWED = new EnumMap<>(AssignmentStatus.class);

    static {
        ALLOWED.put(AssignmentStatus.ASSIGNED, EnumSet.of(AssignmentStatus.PICKED_UP, AssignmentStatus.FAILED,
                AssignmentStatus.CANCELLED));
        ALLOWED.put(AssignmentStatus.PICKED_UP, EnumSet.of(AssignmentStatus.DELIVERED, AssignmentStatus.FAILED));
        for (AssignmentStatus finalState : new AssignmentStatus[]{AssignmentStatus.DELIVERED,
                AssignmentStatus.FAILED, AssignmentStatus.CANCELLED}) {
            ALLOWED.put(finalState, EnumSet.noneOf(AssignmentStatus.class));
        }
    }

    private AssignmentTransitions() {
    }

    public static boolean isAllowed(AssignmentStatus from, AssignmentStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    /** An assignment that still needs someone to act: it blocks a new assignment for the same reservation. */
    public static boolean isOpen(AssignmentStatus status) {
        return status == AssignmentStatus.ASSIGNED || status == AssignmentStatus.PICKED_UP;
    }

    /** @throws PickupConflictException if the move is not allowed */
    public static void require(AssignmentStatus from, AssignmentStatus to) {
        if (isAllowed(from, to)) {
            return;
        }
        if (!isOpen(from)) {
            throw new PickupConflictException(Reason.ALREADY_CLOSED, "This pickup is already closed.");
        }
        String why = to == AssignmentStatus.CANCELLED
                ? "The food has already been picked up, so this can no longer be cancelled. Mark it as failed instead."
                : "This pickup cannot move from " + from.name().toLowerCase().replace('_', ' ') + " to "
                        + to.name().toLowerCase().replace('_', ' ') + ".";
        throw new PickupConflictException(Reason.INVALID_STATE, why);
    }
}
