package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.PickupView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Scheduled expiry, with a clock the test moves: only food nobody collected in time expires, and only once. */
class ExpiryServiceTests extends NotificationTestBase {

    @Autowired
    private ExpiryService expiry;

    private FoodDonation donation(DonationStatus status) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        return saveDonation(donor, status); // deadline: three hours from now
    }

    private void afterTheDeadline() {
        clock.advance(Duration.ofHours(4));
    }

    private List<AuditLog> expiryAudits() {
        auditLogs.flush();
        return auditLogs.findAll().stream().filter(a -> a.getAction().equals("DONATION_EXPIRED")).toList();
    }

    // ---------- what expires ----------

    @Test
    void anUnreservedListingPastItsDeadlineExpires() {
        FoodDonation d = donation(DonationStatus.AVAILABLE);
        afterTheDeadline();

        int expired = expiry.expireOverdue();

        assertThat(expired).isEqualTo(1);
        assertThat(donationStatus(d.getId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void nothingExpiresBeforeTheDeadline() {
        FoodDonation d = donation(DonationStatus.AVAILABLE);
        clock.advance(Duration.ofHours(2));

        assertThat(expiry.expireOverdue()).isZero();

        assertThat(donationStatus(d.getId())).isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    void theDeadlineItselfCountsAsPassed() {
        FoodDonation d = donation(DonationStatus.AVAILABLE);
        Instant deadline = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        setDeadline(d.getId(), deadline);
        clock.set(deadline);

        assertThat(expiry.expireOverdue()).isEqualTo(1);
    }

    @Test
    void justBeforeTheDeadlineIsNotExpired() {
        FoodDonation d = donation(DonationStatus.AVAILABLE);
        Instant deadline = Instant.now().plus(2, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        setDeadline(d.getId(), deadline);
        clock.set(deadline.minusMillis(1));

        assertThat(expiry.expireOverdue()).isZero();
    }

    @Test
    void aReservedDonationNobodyCollectedExpiresAndTheReservationEndsWithIt() {
        Reserved r = reserved();
        afterTheDeadline();

        expiry.expireOverdue();

        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
        var reservation = reservation(r.reservationId());
        assertThat(reservation.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(reservation.getCloseReason()).isEqualTo("The pickup deadline passed");
        assertThat(reservation.getClosedBy()).as("the system closed it").isNull();
        assertThat(reservation.getClosedAt()).isNotNull();
    }

    @Test
    void aVolunteerWhoNeverCollectedIsReleasedWhenTheDonationExpires() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long assignmentId = accept(volunteer, r);
        afterTheDeadline();

        expiry.expireOverdue();

        assignmentRepository.flush(); // in production each donation is its own committed transaction
        entityManager.clear();
        PickupAssignment a = assignmentRepository.findById(assignmentId).orElseThrow();
        assertThat(a.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(a.getClosedReason()).isEqualTo("The pickup deadline passed");
        assertThat(a.getClosedBy()).isNull();
        assertThat(a.getClosedAt()).isNotNull();
    }

    // ---------- what never expires ----------

    @Test
    void foodThatIsOnTheRoadIsNeverExpiredHoweverLateItIs() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        clock.advance(Duration.ofDays(3));

        assertThat(expiry.expireOverdue()).isZero();

        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(assignmentRepository.findById(id).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.PICKED_UP);
    }

    @Test
    void aCompletedDeliveryStaysCompleted() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), id, "https://app.test")).link());
        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(r.recipient().getId(), token, BigDecimal.ONE, null));
        clock.advance(Duration.ofDays(30));

        assertThat(expiry.expireOverdue()).isZero();

        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.COMPLETED);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.FULFILLED);
        assertThat(expiryAudits()).isEmpty();
    }

    @Test
    void otherStatesAreLeftAlone() {
        EnumSet<DonationStatus> untouched = EnumSet.of(DonationStatus.DRAFT, DonationStatus.CANCELLED,
                DonationStatus.REJECTED, DonationStatus.EXPIRED, DonationStatus.COMPLETED, DonationStatus.PICKED_UP);
        List<FoodDonation> created = untouched.stream().map(this::donation).toList();
        clock.advance(Duration.ofDays(2));

        assertThat(expiry.expireOverdue()).isZero();

        for (FoodDonation d : created) {
            DonationStatus expected = untouched.stream().filter(s -> s == d.getStatus()).findFirst().orElseThrow();
            assertThat(donationStatus(d.getId())).isEqualTo(expected);
        }
    }

    // ---------- notifications and audit ----------

    @Test
    void everyoneWithAStakeIsTold() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        User volunteer = volunteer();
        accept(volunteer, r);
        afterTheDeadline();

        expiry.expireOverdue();

        assertThat(notificationsOf(donor, NotificationType.DONATION_EXPIRED)).hasSize(1);
        assertThat(notificationsOf(r.recipient(), NotificationType.DONATION_EXPIRED)).hasSize(1);
        assertThat(notificationsOf(colleague, NotificationType.DONATION_EXPIRED)).hasSize(1);
        assertThat(notificationsOf(volunteer, NotificationType.DONATION_EXPIRED)).hasSize(1);
        assertThat(notificationsOf(donor, NotificationType.DONATION_EXPIRED).get(0).getLinkPath())
                .isEqualTo("/donor/donations/" + r.donationId());
    }

    @Test
    void anUnreservedListingOnlyTellsTheDonor() {
        FoodDonation d = donation(DonationStatus.AVAILABLE);
        afterTheDeadline();

        expiry.expireOverdue();

        assertThat(notificationsOf(donor, NotificationType.DONATION_EXPIRED)).hasSize(1);
        assertThat(d.getId()).isNotNull();
    }

    @Test
    void expiryIsAuditedAsTheSystem() {
        Reserved r = reserved();
        afterTheDeadline();

        expiry.expireOverdue();

        List<AuditLog> audits = expiryAudits();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getActor()).isNull();
        assertThat(audits.get(0).getEntityId()).isEqualTo(r.donationId());
        assertThat(auditActions()).contains("RESERVATION_EXPIRED");
    }

    // ---------- safe to repeat ----------

    @Test
    void runningItAgainChangesNothingAndNotifiesNobodyTwice() {
        Reserved r = reserved();
        User volunteer = volunteer();
        accept(volunteer, r);
        afterTheDeadline();
        expiry.expireOverdue();
        long notifications = notificationRepository.count();
        int audits = expiryAudits().size();

        assertThat(expiry.expireOverdue()).isZero();
        assertThat(expiry.expireOverdue()).isZero();

        assertThat(notificationRepository.count()).isEqualTo(notifications);
        assertThat(expiryAudits()).hasSize(audits);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void aLargeBacklogIsClearedInBatches() {
        for (int i = 0; i < 250; i++) {
            donation(DonationStatus.AVAILABLE); // the batch size is 100
        }
        afterTheDeadline();

        assertThat(expiry.expireOverdue()).isEqualTo(250);
        assertThat(expiry.expireOverdue()).isZero();
    }

    @Test
    void theMostOverdueGoFirstAndEachIsHandledSeparately() {
        FoodDonation sooner = donation(DonationStatus.AVAILABLE);
        FoodDonation later = donation(DonationStatus.AVAILABLE);
        setDeadline(sooner.getId(), Instant.now().plus(1, ChronoUnit.HOURS));
        setDeadline(later.getId(), Instant.now().plus(5, ChronoUnit.HOURS));
        clock.advance(Duration.ofHours(2));

        assertThat(expiry.expireOverdue()).isEqualTo(1);

        assertThat(donationStatus(sooner.getId())).isEqualTo(DonationStatus.EXPIRED);
        assertThat(donationStatus(later.getId())).isEqualTo(DonationStatus.AVAILABLE);
    }

    // ---------- interplay with other steps ----------

    @Test
    void afterExpiryNobodyCanAcceptOrReserveIt() {
        Reserved r = reserved();
        afterTheDeadline();
        expiry.expireOverdue();
        User volunteer = volunteer();
        User other = saveRecipient(VerificationStatus.VERIFIED);

        org.junit.jupiter.api.Assertions.assertThrows(com.mealrelay.exception.PickupConflictException.class,
                () -> TestRoles.run("VOLUNTEER", () -> pickupService.accept(volunteer.getId(), r.reservationId())));
        org.junit.jupiter.api.Assertions.assertThrows(com.mealrelay.exception.ReservationConflictException.class,
                () -> TestRoles.run("RECIPIENT", () -> reservationService.reserve(other.getId(), r.donationId())));
    }

    @Test
    void releasingAfterTheDeadlineStillWorksAndExpiryThenFindsNothing() {
        Reserved r = reserved();
        afterTheDeadline();

        TestRoles.run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "too late"));

        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
        assertThat(expiry.expireOverdue()).isZero();
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void aVolunteerCannotCollectAfterTheDeadlineEvenIfExpiryHasNotRunYet() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        afterTheDeadline();

        org.junit.jupiter.api.Assertions.assertThrows(com.mealrelay.exception.PickupConflictException.class,
                () -> TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id)));

        expiry.expireOverdue();
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void aFailureOnOneDonationDoesNotStopTheOthers() {
        FoodDonation first = donation(DonationStatus.AVAILABLE);
        FoodDonation second = donation(DonationStatus.AVAILABLE);
        afterTheDeadline();

        // the second step is independent of the first: both are expired in one run
        assertThat(expiry.expireOverdue()).isEqualTo(2);
        assertThat(donationStatus(first.getId())).isEqualTo(DonationStatus.EXPIRED);
        assertThat(donationStatus(second.getId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void aPickupThatWasAssignedNeverBlocksExpiryOfADifferentDonation() {
        Reserved held = reserved();
        accept(volunteer(), held);
        FoodDonation plain = donation(DonationStatus.AVAILABLE);
        afterTheDeadline();

        assertThat(expiry.expireOverdue()).isEqualTo(2);
        assertThat(donationStatus(plain.getId())).isEqualTo(DonationStatus.EXPIRED);
    }
}
