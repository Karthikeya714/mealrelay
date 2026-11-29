package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.exception.InvalidDonationStateException;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DonationTransitionsTests {

    private static final Map<DonationStatus, Set<DonationStatus>> EXPECTED = Map.of(
            DonationStatus.DRAFT, EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.CANCELLED),
            DonationStatus.AVAILABLE, EnumSet.of(DonationStatus.RESERVED, DonationStatus.CANCELLED,
                    DonationStatus.EXPIRED, DonationStatus.REJECTED),
            DonationStatus.RESERVED, EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.PICKED_UP,
                    DonationStatus.EXPIRED),
            // EXPIRED here is a failed delivery: the food was collected but could not be handed over
            DonationStatus.PICKED_UP, EnumSet.of(DonationStatus.COMPLETED, DonationStatus.EXPIRED),
            DonationStatus.COMPLETED, EnumSet.noneOf(DonationStatus.class),
            DonationStatus.EXPIRED, EnumSet.noneOf(DonationStatus.class),
            DonationStatus.CANCELLED, EnumSet.noneOf(DonationStatus.class),
            DonationStatus.REJECTED, EnumSet.noneOf(DonationStatus.class));

    @Test
    void everyPairOfStatesMatchesTheDocumentedTable() {
        for (DonationStatus from : DonationStatus.values()) {
            for (DonationStatus to : DonationStatus.values()) {
                assertThat(DonationTransitions.isAllowed(from, to))
                        .as(from + " -> " + to)
                        .isEqualTo(EXPECTED.get(from).contains(to));
            }
        }
    }

    @Test
    void tableCoversEveryStatus() {
        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrder(DonationStatus.values());
    }

    @Test
    void finalStatesCannotMoveAnywhere() {
        for (DonationStatus finalState : EnumSet.of(DonationStatus.COMPLETED, DonationStatus.EXPIRED,
                DonationStatus.CANCELLED, DonationStatus.REJECTED)) {
            for (DonationStatus to : DonationStatus.values()) {
                assertThat(DonationTransitions.isAllowed(finalState, to)).as(finalState + " -> " + to).isFalse();
            }
        }
    }

    @Test
    void aStateCanNeverMoveToItself() {
        for (DonationStatus status : DonationStatus.values()) {
            assertThat(DonationTransitions.isAllowed(status, status)).isFalse();
        }
    }

    @Test
    void collectedFoodCanNeverBeCancelledOrGoBackOnTheShelf() {
        for (DonationStatus to : EnumSet.of(DonationStatus.CANCELLED, DonationStatus.AVAILABLE,
                DonationStatus.RESERVED, DonationStatus.REJECTED)) {
            assertThat(DonationTransitions.isAllowed(DonationStatus.PICKED_UP, to)).as("PICKED_UP -> " + to).isFalse();
        }
    }

    @Test
    void completedDonationsCanNeverExpireOrBeCancelled() {
        assertThat(DonationTransitions.isAllowed(DonationStatus.COMPLETED, DonationStatus.EXPIRED)).isFalse();
        assertThat(DonationTransitions.isAllowed(DonationStatus.COMPLETED, DonationStatus.CANCELLED)).isFalse();
    }

    @Test
    void aFailedDeliveryIsTheOnlyWayCollectedFoodExpires() {
        assertThat(DonationTransitions.isAllowed(DonationStatus.PICKED_UP, DonationStatus.EXPIRED)).isTrue();
        assertThat(DonationTransitions.isAllowed(DonationStatus.PICKED_UP, DonationStatus.COMPLETED)).isTrue();
    }

    @Test
    void reservedDonationMustBeReleasedBeforeItCanBeCancelled() {
        assertThat(DonationTransitions.isAllowed(DonationStatus.RESERVED, DonationStatus.CANCELLED)).isFalse();
        assertThat(DonationTransitions.isAllowed(DonationStatus.RESERVED, DonationStatus.AVAILABLE)).isTrue();
    }

    @Test
    void requireThrowsForForbiddenMoves() {
        assertThatThrownBy(() -> DonationTransitions.require(DonationStatus.COMPLETED, DonationStatus.AVAILABLE))
                .isInstanceOf(InvalidDonationStateException.class);
        DonationTransitions.require(DonationStatus.DRAFT, DonationStatus.AVAILABLE);
    }

    @Test
    void onlyDraftAndAvailableDonationsAreEditable() {
        for (DonationStatus status : DonationStatus.values()) {
            boolean expected = status == DonationStatus.DRAFT || status == DonationStatus.AVAILABLE;
            assertThat(DonationTransitions.isEditable(status)).as(status.name()).isEqualTo(expected);
        }
    }
}
