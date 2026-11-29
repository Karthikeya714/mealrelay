package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DeliveryConfirmation;
import com.mealrelay.entity.DeliveryStatus;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PickupDeliveryNotificationAuditPersistenceTests extends PersistenceTestBase {

    private User admin;
    private User donor;
    private User volunteer;
    private FoodDonation donation;
    private DonationReservation reservation;

    @BeforeEach
    void createReservation() {
        admin = savedUser(Role.ADMIN);
        donor = savedUser(Role.DONOR);
        volunteer = savedUser(Role.VOLUNTEER);
        donation = savedAvailableDonation(donor);
        Organization recipientOrg = savedVerifiedRecipientOrganization(admin);
        reservation = savedReservation(donation, recipientOrg, savedRecipientUser(recipientOrg));
    }

    private PickupAssignment newVolunteerAssignment() {
        return new PickupAssignment(reservation, TransportMode.VOLUNTEER, volunteer);
    }

    // ---------- PickupAssignment ----------

    @Test
    void savesAndLoadsAssignment() {
        PickupAssignment saved = assignments.saveAndFlush(newVolunteerAssignment());
        em.clear();

        PickupAssignment loaded = assignments.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(loaded.getVolunteer().getId()).isEqualTo(volunteer.getId());
        assertThat(loaded.getAssignedAt()).isNotNull();
    }

    @Test
    void volunteerModeRequiresAVolunteer() {
        assertConstraintViolated("ck_pickup_assignments_volunteer_required", () ->
                assignments.saveAndFlush(new PickupAssignment(reservation, TransportMode.VOLUNTEER, null)));
    }

    @Test
    void recipientTransportDoesNotNeedAVolunteer() {
        PickupAssignment saved = assignments.saveAndFlush(
                new PickupAssignment(reservation, TransportMode.RECIPIENT_TRANSPORT, null));

        assertThat(saved.getId()).isNotNull();
    }

    @Test
    void reservationCannotHaveTwoOpenAssignments() {
        assignments.saveAndFlush(newVolunteerAssignment());

        assertConstraintViolated("uq_pickup_assignments_one_open", () ->
                assignments.saveAndFlush(newVolunteerAssignment()));
    }

    @Test
    void failedAssignmentCanBeReassignedAndHistoryIsKept() {
        PickupAssignment first = assignments.saveAndFlush(newVolunteerAssignment());
        first.recordClosed(AssignmentStatus.FAILED, now(), "Volunteer did not arrive");
        assignments.saveAndFlush(first);

        PickupAssignment second = assignments.saveAndFlush(newVolunteerAssignment());
        em.clear();

        List<PickupAssignment> history = assignments.findByReservationIdOrderByAssignedAtAsc(reservation.getId());
        assertThat(history).extracting(PickupAssignment::getStatus)
                .containsExactly(AssignmentStatus.FAILED, AssignmentStatus.ASSIGNED);
        assertThat(history.get(1).getId()).isEqualTo(second.getId());
    }

    @Test
    void failedAssignmentMustRecordWhenItClosed() {
        PickupAssignment assignment = assignments.saveAndFlush(newVolunteerAssignment());

        assertConstraintViolated("ck_pickup_assignments_closed_timestamp", () ->
                jdbc.update("UPDATE pickup_assignments SET status = 'FAILED' WHERE id = ?", assignment.getId()));
    }

    @Test
    void pickedUpAssignmentMustRecordPickupTime() {
        PickupAssignment assignment = assignments.saveAndFlush(newVolunteerAssignment());

        assertConstraintViolated("ck_pickup_assignments_picked_up_timestamp", () ->
                jdbc.update("UPDATE pickup_assignments SET status = 'PICKED_UP' WHERE id = ?", assignment.getId()));
    }

    // ---------- DeliveryConfirmation ----------

    private PickupAssignment deliveredAssignment() {
        PickupAssignment assignment = assignments.saveAndFlush(newVolunteerAssignment());
        assignment.recordPickedUp(now());
        assignment.recordDelivered(now());
        return assignments.saveAndFlush(assignment);
    }

    @Test
    void savesConfirmedDeliveryWithActualQuantity() {
        PickupAssignment assignment = deliveredAssignment();
        DeliveryConfirmation confirmation = new DeliveryConfirmation(assignment);
        confirmation.confirm(new BigDecimal("11.750"), reservation.getReservedBy(), now());
        deliveries.saveAndFlush(confirmation);
        em.clear();

        DeliveryConfirmation loaded = deliveries.findByAssignmentId(assignment.getId()).orElseThrow();

        assertThat(loaded.getStatus()).isEqualTo(DeliveryStatus.CONFIRMED);
        assertThat(loaded.getDeliveredQuantity()).isEqualByComparingTo("11.750");
        assertThat(loaded.getConfirmedBy().getId()).isEqualTo(reservation.getReservedBy().getId());
    }

    @Test
    void assignmentCannotHaveTwoDeliveryConfirmations() {
        PickupAssignment assignment = deliveredAssignment();
        deliveries.saveAndFlush(new DeliveryConfirmation(assignment));

        assertConstraintViolated("uq_delivery_confirmations_assignment", () ->
                deliveries.saveAndFlush(new DeliveryConfirmation(assignment)));
    }

    @Test
    void confirmedDeliveryMustBeComplete() {
        DeliveryConfirmation confirmation = deliveries.saveAndFlush(new DeliveryConfirmation(deliveredAssignment()));

        assertConstraintViolated("ck_delivery_confirmations_confirmed_complete", () ->
                jdbc.update("UPDATE delivery_confirmations SET status = 'CONFIRMED' WHERE id = ?",
                        confirmation.getId()));
    }

    @Test
    void deliveredQuantityMustBePositive() {
        DeliveryConfirmation confirmation = new DeliveryConfirmation(deliveredAssignment());
        confirmation.confirm(BigDecimal.ZERO, reservation.getReservedBy(), now());

        assertFailsWith(ConstraintViolationException.class, () -> deliveries.saveAndFlush(confirmation));
    }

    // ---------- Notification ----------

    @Test
    void savesNotificationAndFindsUnreadOnes() {
        Notification unread = notifications.saveAndFlush(new Notification(donor,
                NotificationType.DONATION_RESERVED, "Reserved", "Your donation was reserved."));
        Notification read = new Notification(donor, NotificationType.DONATION_DELIVERED, "Delivered", "Delivered.");
        read.markRead(now());
        notifications.saveAndFlush(read);
        em.clear();

        assertThat(notifications.findByRecipientIdAndReadAtIsNull(donor.getId()))
                .extracting(Notification::getId).containsExactly(unread.getId());
    }

    @Test
    void tracksDeliveryAttemptsAndStatus() {
        Notification notification = new Notification(donor, NotificationType.DEADLINE_REMINDER, "Soon", "Deadline near.");
        notification.setDonation(donation);
        notifications.saveAndFlush(notification);

        notification.recordAttempt(NotificationStatus.FAILED, now());
        notification.recordAttempt(NotificationStatus.DELIVERED, now());
        notifications.saveAndFlush(notification);
        em.clear();

        Notification loaded = notifications.findById(notification.getId()).orElseThrow();
        assertThat(loaded.getDeliveryAttempts()).isEqualTo(2);
        assertThat(loaded.getStatus()).isEqualTo(NotificationStatus.DELIVERED);
        assertThat(loaded.getDonation().getId()).isEqualTo(donation.getId());
    }

    @Test
    void databaseRejectsUnknownNotificationType() {
        assertConstraintViolated("ck_notifications_type", () -> jdbc.update(
                "INSERT INTO notifications (recipient_user_id, type, title, message) VALUES (?, 'SPAM', 't', 'm')",
                donor.getId()));
    }

    @Test
    void databaseRejectsNegativeDeliveryAttempts() {
        Notification notification = notifications.saveAndFlush(
                new Notification(donor, NotificationType.PICKUP_ASSIGNED, "Assigned", "Assigned."));

        assertConstraintViolated("ck_notifications_attempts_non_negative", () ->
                jdbc.update("UPDATE notifications SET delivery_attempts = -1 WHERE id = ?", notification.getId()));
    }

    // ---------- AuditLog ----------

    @Test
    void savesAuditEntriesForAnEntityInOrder() {
        auditLogs.saveAndFlush(new AuditLog(admin, "ORGANIZATION_VERIFIED", "Organization", 7L, "approved"));
        auditLogs.saveAndFlush(new AuditLog(null, "RESERVATION_EXPIRED", "Organization", 7L, null));
        auditLogs.saveAndFlush(new AuditLog(admin, "OTHER", "Organization", 8L, null));
        em.clear();

        List<AuditLog> entries = auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("Organization", 7L);

        assertThat(entries).extracting(AuditLog::getAction)
                .containsExactly("ORGANIZATION_VERIFIED", "RESERVATION_EXPIRED");
        assertThat(entries.get(0).getActor().getId()).isEqualTo(admin.getId());
        assertThat(entries.get(1).getActor()).as("system action has no actor").isNull();
        assertThat(entries.get(0).getOccurredAt()).isNotNull();
    }

    @Test
    void blankAuditActionFailsBeanValidation() {
        assertFailsWith(ConstraintViolationException.class, () ->
                auditLogs.saveAndFlush(new AuditLog(admin, " ", "Organization", 1L, null)));
    }
}
