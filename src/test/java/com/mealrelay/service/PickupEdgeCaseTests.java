package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.PickupView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.User;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** Corner cases of the pickup workflow that the main tests do not reach: repeated clicks, long reasons, wrong people. */
class PickupEdgeCaseTests extends NotificationTestBase {

    @Test
    void pressingFailOrCancelTwiceIsHarmlessAndChangesNothingTheSecondTime() {
        User volunteer = volunteer();
        Reserved r = reserved();
        Long cancelled = accept(volunteer, r);
        PickupView first = TestRoles.as("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), cancelled, null));
        PickupView second = TestRoles.as("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), cancelled, null));
        assertThat(first.status()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(second.status()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(second.closedAt()).isEqualTo(first.closedAt());

        Long failing = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), failing));
        PickupView failed = TestRoles.as("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), failing, "Flat tyre"));
        PickupView again = TestRoles.as("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), failing, "Flat tyre"));
        assertThat(failed.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(again.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(again.closedAt()).isEqualTo(failed.closedAt());
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void aReasonLongerThanTheLimitIsRefusedAndNothingChanges() {
        User volunteer = volunteer();
        Reserved r = reserved();
        Long id = accept(volunteer, r);
        String tooLong = "x".repeat(501);

        assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), id, tooLong)))
                .isInstanceOfSatisfying(PickupConflictException.class, e -> assertThat(e.getReason()).isEqualTo(Reason.INVALID_REASON));
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), id, tooLong)))
                .isInstanceOfSatisfying(PickupConflictException.class, e -> assertThat(e.getReason()).isEqualTo(Reason.INVALID_REASON));
        assertThat(TestRoles.as("VOLUNTEER", () -> pickupService.get(volunteer.getId(), id)).status()).isEqualTo(AssignmentStatus.PICKED_UP);
    }

    @Test
    void aFailureWithoutAReasonIsRefused() {
        User volunteer = volunteer();
        Reserved r = reserved();
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        for (String blank : new String[]{null, "", "   "}) {
            assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), id, blank)))
                    .isInstanceOfSatisfying(PickupConflictException.class, e -> assertThat(e.getReason()).isEqualTo(Reason.INVALID_REASON));
        }
    }

    @Test
    void anotherVolunteerCannotFailOrCancelSomeoneElsesPickup() {
        User volunteer = volunteer();
        User other = volunteer();
        Reserved r = reserved();
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> pickupService.fail(other.getId(), id, "Not mine")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> pickupService.cancel(other.getId(), id, "Not mine")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(TestRoles.as("VOLUNTEER", () -> pickupService.get(volunteer.getId(), id)).status()).isEqualTo(AssignmentStatus.PICKED_UP);
    }
}
