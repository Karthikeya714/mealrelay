package com.mealrelay.service;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Expires one overdue donation in its own transaction. See {@link ExpiryService} for the rules.
 *
 * <p>Locks are taken in the same order as every pickup step (reservation, then assignment), so expiry and a
 * volunteer's or recipient's action on the same donation run one after the other. The decisive step is a single
 * conditional UPDATE: it expires the donation only if it is still AVAILABLE or RESERVED and past its deadline.
 */
@Component
public class ExpiryProcessor {

    private static final Logger log = LoggerFactory.getLogger(ExpiryProcessor.class);
    static final EnumSet<DonationStatus> EXPIRABLE = EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.RESERVED);
    private static final EnumSet<AssignmentStatus> OPEN = EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.PICKED_UP);
    private static final String REASON = "The pickup deadline passed";

    private final FoodDonationRepository donations;
    private final DonationReservationRepository reservations;
    private final PickupAssignmentRepository assignments;
    private final AuditLogRepository auditLogs;
    private final NotificationService notificationService;

    public ExpiryProcessor(FoodDonationRepository donations, DonationReservationRepository reservations,
                           PickupAssignmentRepository assignments, AuditLogRepository auditLogs,
                           NotificationService notificationService) {
        this.donations = donations;
        this.reservations = reservations;
        this.assignments = assignments;
        this.auditLogs = auditLogs;
        this.notificationService = notificationService;
    }

    /** @return true if this call expired the donation, false if there was nothing to do */
    @Transactional
    public boolean expireOne(Long donationId, Instant now) {
        FoodDonation donation = donations.findById(donationId).orElse(null);
        if (donation == null || !EXPIRABLE.contains(donation.getStatus()) || donation.getPickupDeadline().isAfter(now)) {
            return false;
        }
        Long reservationId = reservations.findActiveReservationId(donationId, ReservationStatus.ACTIVE).orElse(null);
        NotificationService.Subject subject = null;
        List<Long> cancellableAssignmentIds = List.of();

        if (reservationId != null) {
            DonationReservation reservation = reservations.lockById(reservationId).orElse(null);
            if (reservation == null || reservation.getStatus() != ReservationStatus.ACTIVE) {
                return false; // released or fulfilled a moment ago; the next run looks again
            }
            List<PickupAssignment> open = assignments.lockOpenByReservationId(reservationId, OPEN);
            if (open.stream().anyMatch(a -> a.getStatus() == AssignmentStatus.PICKED_UP)) {
                return false; // the food is on the road: it is delivered or fails, it does not expire
            }
            cancellableAssignmentIds = open.stream().map(PickupAssignment::getId).toList();
            subject = NotificationService.Subject.of(reservation, open.isEmpty() ? null : open.get(0));
        } else {
            subject = new NotificationService.Subject(donationId, donation.getTitle(), donation.getDonor().getId(),
                    null, null, null, null, null, null);
        }

        // the decisive step; it also flushes and clears the persistence context
        if (donations.expire(donationId, now, DonationStatus.EXPIRED, EXPIRABLE) != 1) {
            return false;
        }

        boolean hadReservation = reservationId != null;
        if (hadReservation) {
            DonationReservation reservation = reservations.findById(reservationId).orElseThrow();
            reservation.close(ReservationStatus.EXPIRED, null, now, REASON);
            for (Long assignmentId : cancellableAssignmentIds) {
                Optional<PickupAssignment> pickup = assignments.findById(assignmentId);
                pickup.ifPresent(a -> {
                    if (a.getStatus() == AssignmentStatus.ASSIGNED) {
                        a.recordClosed(AssignmentStatus.CANCELLED, now, REASON, null);
                    }
                });
            }
        }
        auditLogs.save(new AuditLog(null, "DONATION_EXPIRED", "FoodDonation", donationId,
                (hadReservation ? "reserved, reservation expired" : "unreserved") + ", " + donation.getStatus() + " -> EXPIRED"));
        if (hadReservation) {
            auditLogs.save(new AuditLog(null, "RESERVATION_EXPIRED", "DonationReservation", reservationId,
                    "pickup deadline passed, donation=" + donationId));
        }
        notificationService.donationExpired(subject);
        log.info("Donation id={} expired (reservation={})", donationId, reservationId);
        return true;
    }
}
