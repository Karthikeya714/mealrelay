package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.PickupView;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.ReservationConflictException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Which events create which notifications, for whom, and what they say. */
class NotificationEventTests extends NotificationTestBase {

    private static final String SECRET_ADDRESS = "1 Test Street";

    private long totalNotifications() {
        notificationRepository.flush();
        return notificationRepository.count();
    }

    private PickupView pickedUp(User volunteer, Reserved r) {
        Long id = accept(volunteer, r);
        return TestRoles.as("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
    }

    // ---------- reserved ----------

    @Test
    void reservingTellsTheDonorAndNobodyElse() {
        Reserved r = reserved();

        List<Notification> forDonor = notificationsOf(donor);

        assertThat(forDonor).hasSize(1);
        Notification n = forDonor.get(0);
        assertThat(n.getType()).isEqualTo(NotificationType.DONATION_RESERVED);
        assertThat(n.getMessage()).contains(r.recipient().getOrganization().getName()).contains("Donation");
        assertThat(n.getLinkPath()).isEqualTo("/donor/donations/" + r.donationId());
        assertThat(n.getDonation().getId()).isEqualTo(r.donationId());
        assertThat(n.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(n.getDeliveryAttempts()).isZero();
        assertThat(n.getReadAt()).isNull();
        assertThat(notificationsOf(r.recipient())).as("the person who reserved is not told about it").isEmpty();
    }

    @Test
    void aFailedReservationLeavesNoNotificationBehind() {
        Reserved r = reserved();
        User other = saveRecipient(VerificationStatus.VERIFIED);
        long before = totalNotifications();

        org.junit.jupiter.api.Assertions.assertThrows(ReservationConflictException.class,
                () -> TestRoles.run("RECIPIENT", () -> reservationService.reserve(other.getId(), r.donationId())));

        assertThat(totalNotifications()).isEqualTo(before);
    }

    // ---------- released ----------

    @Test
    void aRecipientReleasingTellsTheDonor() {
        Reserved r = reserved();

        TestRoles.run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "plans changed"));

        List<Notification> released = notificationsOf(donor, NotificationType.RESERVATION_RELEASED);
        assertThat(released).hasSize(1);
        assertThat(released.get(0).getMessage()).contains("released its reservation").contains("available");
        assertThat(notificationsOf(r.recipient())).isEmpty();
    }

    @Test
    void aDonorReleasingTellsEveryoneInTheRecipientOrganizationButNotTheDonor() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());

        TestRoles.run("DONOR", () -> reservationService.cancel(donor.getId(), r.reservationId(), "spoiled"));

        assertThat(notificationsOf(r.recipient(), NotificationType.RESERVATION_RELEASED)).hasSize(1);
        assertThat(notificationsOf(colleague, NotificationType.RESERVATION_RELEASED)).hasSize(1);
        assertThat(notificationsOf(donor, NotificationType.RESERVATION_RELEASED)).isEmpty();
        assertThat(notificationsOf(colleague, NotificationType.RESERVATION_RELEASED).get(0).getLinkPath())
                .isEqualTo("/recipient/reservations/" + r.reservationId());
    }

    @Test
    void aDisabledColleagueIsNotNotified() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        colleague.setEnabled(false);
        users.saveAndFlush(colleague);

        TestRoles.run("DONOR", () -> reservationService.cancel(donor.getId(), r.reservationId(), "spoiled"));

        assertThat(notificationsOf(colleague)).isEmpty();
        assertThat(notificationsOf(r.recipient())).hasSize(1);
    }

    @Test
    void releasingAlsoTellsAVolunteerWhosePickupWasCancelledWithIt() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long assignmentId = accept(volunteer, r);

        TestRoles.run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "plans changed"));

        List<Notification> forVolunteer = notificationsOf(volunteer, NotificationType.PICKUP_CANCELLED);
        assertThat(forVolunteer).hasSize(1);
        assertThat(forVolunteer.get(0).getLinkPath()).isEqualTo("/volunteer/assignments/" + assignmentId);
    }

    // ---------- assigned ----------

    @Test
    void aVolunteerAcceptingTellsTheDonorAndTheRecipientOrganizationNotTheVolunteer() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        User volunteer = volunteer();

        Long assignmentId = accept(volunteer, r);

        List<Notification> forDonor = notificationsOf(donor, NotificationType.PICKUP_ASSIGNED);
        assertThat(forDonor).hasSize(1);
        assertThat(forDonor.get(0).getMessage()).contains(volunteer.getDisplayName());
        assertThat(notificationsOf(r.recipient(), NotificationType.PICKUP_ASSIGNED)).hasSize(1);
        assertThat(notificationsOf(colleague, NotificationType.PICKUP_ASSIGNED)).hasSize(1);
        assertThat(notificationsOf(volunteer)).as("you are not told about what you just did").isEmpty();
        assertThat(notificationsOf(r.recipient(), NotificationType.PICKUP_ASSIGNED).get(0).getLinkPath())
                .isEqualTo("/recipient/reservations/" + r.reservationId());
        assertThat(assignmentId).isNotNull();
    }

    @Test
    void selfCollectionTellsOnlyTheDonor() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());

        TestRoles.run("RECIPIENT", () -> pickupService.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));

        List<Notification> forDonor = notificationsOf(donor, NotificationType.PICKUP_ASSIGNED);
        assertThat(forDonor).hasSize(1);
        assertThat(forDonor.get(0).getMessage()).contains("collect it themselves");
        assertThat(notificationsOf(colleague, NotificationType.PICKUP_ASSIGNED)).isEmpty();
    }

    // ---------- picked up ----------

    @Test
    void pickingUpTellsTheDonorAndTheRecipientOrganization() {
        Reserved r = reserved();
        User volunteer = volunteer();

        pickedUp(volunteer, r);

        assertThat(notificationsOf(donor, NotificationType.DONATION_PICKED_UP)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.DONATION_PICKED_UP)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.DONATION_PICKED_UP).get(0).getMessage())
                .contains(volunteer.getDisplayName()).contains("on its way");
        assertThat(notificationsOf(volunteer, NotificationType.DONATION_PICKED_UP)).isEmpty();
    }

    // ---------- cancelled / failed ----------

    @Test
    void aVolunteerWithdrawingTellsTheDonorAndTheRecipient() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);

        TestRoles.run("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), id, null));

        assertThat(notificationsOf(donor, NotificationType.PICKUP_CANCELLED)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.PICKUP_CANCELLED)).hasSize(1);
        assertThat(notificationsOf(volunteer, NotificationType.PICKUP_CANCELLED)).isEmpty();
        assertThat(notificationsOf(donor, NotificationType.PICKUP_CANCELLED).get(0).getMessage())
                .contains("back on the volunteers' board");
    }

    @Test
    void theRecipientRemovingAVolunteerTellsTheVolunteer() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);

        TestRoles.run("RECIPIENT", () -> pickupService.cancel(r.recipient().getId(), id, "no answer on the phone"));

        List<Notification> forVolunteer = notificationsOf(volunteer, NotificationType.PICKUP_CANCELLED);
        assertThat(forVolunteer).hasSize(1);
        assertThat(forVolunteer.get(0).getMessage()).doesNotContain("no answer on the phone");
        assertThat(notificationsOf(donor, NotificationType.PICKUP_CANCELLED)).isEmpty();
    }

    @Test
    void aFailureTellsEveryoneInvolvedExceptTheReporter() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = pickedUp(volunteer, r);

        TestRoles.run("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), onTheWay.id(), "road closed"));

        assertThat(notificationsOf(donor, NotificationType.PICKUP_FAILED)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.PICKUP_FAILED)).hasSize(1);
        assertThat(notificationsOf(volunteer, NotificationType.PICKUP_FAILED)).isEmpty();
        assertThat(notificationsOf(donor, NotificationType.PICKUP_FAILED).get(0).getMessage()).contains("failed after it was collected");
    }

    @Test
    void anAdminFailingAPickupAlsoTellsTheVolunteer() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        User admin = saveUser(Role.ADMIN);

        TestRoles.run("ADMIN", () -> pickupService.fail(admin.getId(), id, "volunteer unreachable"));

        assertThat(notificationsOf(volunteer, NotificationType.PICKUP_FAILED)).hasSize(1);
        assertThat(notificationsOf(donor, NotificationType.PICKUP_FAILED).get(0).getMessage()).contains("back on the volunteers' board");
    }

    // ---------- delivered ----------

    @Test
    void aConfirmedDeliveryTellsTheDonorTheVolunteerAndColleaguesButNotTheConfirmer() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        User volunteer = volunteer();
        PickupView onTheWay = pickedUp(volunteer, r);
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), onTheWay.id(), "https://app.test")).link());

        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(r.recipient().getId(), token, new BigDecimal("4.5"), null));

        List<Notification> forDonor = notificationsOf(donor, NotificationType.DONATION_DELIVERED);
        assertThat(forDonor).hasSize(1);
        assertThat(forDonor.get(0).getMessage()).contains("4.5").contains("kg");
        assertThat(notificationsOf(volunteer, NotificationType.DONATION_DELIVERED)).hasSize(1);
        assertThat(notificationsOf(colleague, NotificationType.DONATION_DELIVERED)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.DONATION_DELIVERED)).isEmpty();
    }

    @Test
    void selfCollectionDeliveryTellsTheDonor() {
        Reserved r = reserved();
        PickupView arranged = TestRoles.as("RECIPIENT",
                () -> pickupService.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));
        TestRoles.run("RECIPIENT", () -> pickupService.markPickedUp(r.recipient().getId(), arranged.id()));

        TestRoles.run("RECIPIENT", () -> pickupService.confirmSelfDelivery(r.recipient().getId(), arranged.id(), BigDecimal.ONE, null));

        assertThat(notificationsOf(donor, NotificationType.DONATION_DELIVERED)).hasSize(1);
    }

    // ---------- what they say ----------

    @Test
    void notificationsNeverContainAddressesPhonesReasonsOrTokens() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = pickedUp(volunteer, r);
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), onTheWay.id(), "https://app.test")).link());
        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(r.recipient().getId(), token, BigDecimal.ONE, "private note"));

        List<Notification> everything = new java.util.ArrayList<>();
        everything.addAll(notificationsOf(donor));
        everything.addAll(notificationsOf(volunteer));
        everything.addAll(notificationsOf(r.recipient()));

        assertThat(everything).isNotEmpty();
        for (Notification n : everything) {
            String text = n.getTitle() + " " + n.getMessage();
            assertThat(text).doesNotContain(SECRET_ADDRESS).doesNotContain("Main Street").doesNotContain(token)
                    .doesNotContain("private note").doesNotContain("@example.test");
            assertThat(n.getLinkPath()).startsWith("/").doesNotStartWith("//").doesNotContain(token);
        }
    }

    @Test
    void aRefusedPickupStepCreatesNoNotification() {
        Reserved r = reserved();
        User volunteer = volunteer();
        User late = volunteer();
        accept(volunteer, r);
        long before = totalNotifications();

        org.junit.jupiter.api.Assertions.assertThrows(PickupConflictException.class,
                () -> TestRoles.run("VOLUNTEER", () -> pickupService.accept(late.getId(), r.reservationId())));

        assertThat(totalNotifications()).isEqualTo(before);
    }

    @Test
    void repeatingTheSameStepDoesNotNotifyTwice() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        accept(volunteer, r); // a double click returns the same pickup

        TestRoles.run("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), id, null));
        TestRoles.run("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), id, null)); // same person again

        assertThat(notificationsOf(donor, NotificationType.PICKUP_ASSIGNED)).hasSize(1);
        assertThat(notificationsOf(donor, NotificationType.PICKUP_CANCELLED)).hasSize(1);
    }
}
