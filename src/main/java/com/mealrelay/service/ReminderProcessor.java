package com.mealrelay.service;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import java.time.Instant;
import java.util.EnumSet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Sends the reminders for one reservation in its own transaction. See {@link ReminderService}. */
@Component
public class ReminderProcessor {

    private final DonationReservationRepository reservations;
    private final PickupAssignmentRepository assignments;
    private final NotificationService notificationService;

    public ReminderProcessor(DonationReservationRepository reservations, PickupAssignmentRepository assignments,
                             NotificationService notificationService) {
        this.reservations = reservations;
        this.assignments = assignments;
        this.notificationService = notificationService;
    }

    /**
     * @return how many reminders were created (0 if everyone was already reminded or the reservation no longer
     *         needs one)
     */
    @Transactional
    public int remindOne(Long reservationId, Instant now, Instant until) {
        DonationReservation reservation = reservations.findById(reservationId).orElse(null);
        if (reservation == null || reservation.getStatus() != ReservationStatus.ACTIVE
                || reservation.getDonation().getStatus() != DonationStatus.RESERVED) {
            return 0;
        }
        Instant deadline = reservation.getDonation().getPickupDeadline();
        if (!deadline.isAfter(now) || deadline.isAfter(until)) {
            return 0;
        }
        // a volunteer who has not collected the food yet is reminded too; one who has needs no reminder
        PickupAssignment waiting = assignments.findFirstByReservationIdAndStatusIn(reservationId,
                EnumSet.of(AssignmentStatus.ASSIGNED)).orElse(null);
        PickupAssignment volunteerPickup = waiting != null && waiting.getTransportMode() == TransportMode.VOLUNTEER ? waiting : null;
        return notificationService.deadlineReminder(NotificationService.Subject.of(reservation, volunteerPickup), deadline);
    }
}
