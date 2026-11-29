package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class AssignmentTransitionsTests {

    private static final Map<AssignmentStatus, Set<AssignmentStatus>> EXPECTED = Map.of(
            AssignmentStatus.ASSIGNED, EnumSet.of(AssignmentStatus.PICKED_UP, AssignmentStatus.FAILED,
                    AssignmentStatus.CANCELLED),
            AssignmentStatus.PICKED_UP, EnumSet.of(AssignmentStatus.DELIVERED, AssignmentStatus.FAILED),
            AssignmentStatus.DELIVERED, EnumSet.noneOf(AssignmentStatus.class),
            AssignmentStatus.FAILED, EnumSet.noneOf(AssignmentStatus.class),
            AssignmentStatus.CANCELLED, EnumSet.noneOf(AssignmentStatus.class));

    @Test
    void everyPairOfStatesMatchesTheDocumentedTable() {
        for (AssignmentStatus from : AssignmentStatus.values()) {
            for (AssignmentStatus to : AssignmentStatus.values()) {
                assertThat(AssignmentTransitions.isAllowed(from, to)).as(from + " -> " + to)
                        .isEqualTo(EXPECTED.get(from).contains(to));
            }
        }
    }

    @Test
    void tableCoversEveryStatus() {
        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrder(AssignmentStatus.values());
    }

    @Test
    void collectedFoodCannotBeCancelledOnlyFailedOrDelivered() {
        assertThat(AssignmentTransitions.isAllowed(AssignmentStatus.PICKED_UP, AssignmentStatus.CANCELLED)).isFalse();
        assertThatThrownBy(() -> AssignmentTransitions.require(AssignmentStatus.PICKED_UP, AssignmentStatus.CANCELLED))
                .isInstanceOfSatisfying(PickupConflictException.class,
                        e -> assertThat(e.getReason()).isEqualTo(Reason.INVALID_STATE));
    }

    @Test
    void closedStatesReportAlreadyClosed() {
        for (AssignmentStatus closed : EnumSet.of(AssignmentStatus.DELIVERED, AssignmentStatus.FAILED,
                AssignmentStatus.CANCELLED)) {
            assertThatThrownBy(() -> AssignmentTransitions.require(closed, AssignmentStatus.PICKED_UP))
                    .isInstanceOfSatisfying(PickupConflictException.class,
                            e -> assertThat(e.getReason()).isEqualTo(Reason.ALREADY_CLOSED));
        }
    }

    @Test
    void onlyAssignedAndPickedUpAreOpen() {
        assertThat(EnumSet.allOf(AssignmentStatus.class).stream().filter(AssignmentTransitions::isOpen))
                .containsExactlyInAnyOrder(AssignmentStatus.ASSIGNED, AssignmentStatus.PICKED_UP);
    }
}
