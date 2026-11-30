package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.config.PickupProperties;
import com.mealrelay.dto.HandoverCode;
import com.mealrelay.dto.HandoverPreview;
import com.mealrelay.dto.PickupTaskView;
import com.mealrelay.dto.PickupView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DeliveryConfirmation;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.HandoverToken;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.DeliveryConfirmationRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.HandoverTokenRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.repository.VolunteerLocationStore;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Collecting and delivering reserved food: volunteer pickups, recipient self-collection and the QR handover.
 * See docs/pickups.md for the full rules.
 *
 * <p><b>Who does what.</b> The <i>carrier</i> is whoever moves the food: the assigned volunteer, or the
 * recipient organization when it collects the food itself. The carrier marks the food picked up or failed. The
 * <i>receiving organization</i> confirms delivery (and the quantity actually received), which is the only way a
 * donation becomes COMPLETED. A volunteer can prove they are at the door with a one-time QR code that the
 * recipient scans; see {@link HandoverTokens}.
 *
 * <p><b>Concurrency.</b> Every change locks rows in the same order (user, reservation, assignment, token) with
 * {@code SELECT ... FOR UPDATE}, so two people acting on one pickup run one after the other and the second sees
 * the first one's result. Two volunteers cannot both accept a task: the second waits for the reservation lock,
 * then finds an open assignment. The partial unique index {@code uq_pickup_assignments_one_open} is the last
 * line of defence. Donation status changes are single conditional UPDATEs, so a step succeeds only if the
 * donation is still in the status the step expects.
 */
@Service
public class PickupService {

    private static final Logger log = LoggerFactory.getLogger(PickupService.class);
    private static final int MAX_TEXT = 500;
    private static final EnumSet<AssignmentStatus> OPEN =
            EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.PICKED_UP);

    private final PickupAssignmentRepository assignments;
    private final DonationReservationRepository reservations;
    private final FoodDonationRepository donations;
    private final UserRepository users;
    private final HandoverTokenRepository tokens;
    private final DeliveryConfirmationRepository deliveries;
    private final AuditLogRepository auditLogs;
    private final RecipientEligibilityService eligibility;
    private final QrCodeRenderer qrCodes;
    private final PickupProperties properties;
    private final NotificationService notificationService;
    private final Clock clock;
    private final ZoneId zone;
    private final VolunteerLocationStore locations;

    public PickupService(PickupAssignmentRepository assignments, DonationReservationRepository reservations,
                         FoodDonationRepository donations, UserRepository users, HandoverTokenRepository tokens,
                         DeliveryConfirmationRepository deliveries, AuditLogRepository auditLogs,
                         RecipientEligibilityService eligibility, QrCodeRenderer qrCodes,
                         PickupProperties properties, NotificationService notificationService, Clock clock,
                         AppProperties appProperties, VolunteerLocationStore locations) {
        this.locations = locations;
        this.notificationService = notificationService;
        this.assignments = assignments;
        this.reservations = reservations;
        this.donations = donations;
        this.users = users;
        this.tokens = tokens;
        this.deliveries = deliveries;
        this.auditLogs = auditLogs;
        this.eligibility = eligibility;
        this.qrCodes = qrCodes;
        this.properties = properties;
        this.clock = clock;
        this.zone = appProperties.timeZone();
    }

    // ---------- claiming a pickup ----------

    /**
     * A volunteer accepts a pickup. Asking again for a pickup the same volunteer already holds returns it, so a
     * double click is harmless.
     *
     * @throws PickupConflictException if someone else holds it, it is no longer open, or the volunteer is at the limit
     */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional
    public PickupView accept(Long volunteerId, Long reservationId) {
        User volunteer = requireVolunteer(volunteerId);
        users.lockById(volunteerId); // this volunteer's own requests run in turn, so their limit is exact
        Instant now = clock.instant();
        DonationReservation reservation = reservations.lockById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));

        Optional<PickupAssignment> held = assignments.findFirstByReservationIdAndStatusIn(reservationId, OPEN);
        if (held.isPresent()) {
            PickupAssignment existing = held.get();
            if (existing.getTransportMode() == TransportMode.VOLUNTEER && existing.getVolunteer() != null
                    && existing.getVolunteer().getId().equals(volunteerId)) {
                return toView(existing, volunteer);
            }
            throw alreadyTaken();
        }
        requireTaskOpen(reservation, now);
        if (assignments.countByVolunteerIdAndStatusIn(volunteerId, OPEN) >= properties.maxActivePerVolunteer()) {
            throw new PickupConflictException(Reason.LIMIT_REACHED, "You already hold "
                    + properties.maxActivePerVolunteer() + " active pickups. Finish one before accepting more.");
        }

        PickupAssignment assignment = new PickupAssignment(reservation, TransportMode.VOLUNTEER, volunteer);
        saveOrConflict(assignment);
        audit(volunteerId, "PICKUP_ASSIGNED", assignment.getId(),
                "reservation=" + reservationId + ", mode=VOLUNTEER");
        notificationService.pickupAssigned(NotificationService.Subject.of(reservation, assignment), volunteerId, false);
        log.info("Volunteer id={} accepted pickup of reservation id={}", volunteerId, reservationId);
        return toView(assignment, volunteer);
    }

    /**
     * The reserving organization says it will collect the food itself. The pickup then no longer appears on the
     * volunteers' board.
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional
    public PickupView arrangeSelfCollection(Long userId, Long reservationId) {
        User actor = requireActiveUser(userId);
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        Instant now = clock.instant();
        DonationReservation reservation = reservations.lockById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found"));
        if (!reservation.getRecipientOrganization().getId().equals(organization.getId())) {
            throw new AccessDeniedException("Not your reservation");
        }

        Optional<PickupAssignment> held = assignments.findFirstByReservationIdAndStatusIn(reservationId, OPEN);
        if (held.isPresent()) {
            if (held.get().getTransportMode() == TransportMode.RECIPIENT_TRANSPORT) {
                return toView(held.get(), actor);
            }
            throw new PickupConflictException(Reason.ALREADY_TAKEN,
                    "A volunteer has already accepted this pickup. Cancel their assignment first if you want to collect it yourselves.");
        }
        requireTaskOpen(reservation, now);

        PickupAssignment assignment = new PickupAssignment(reservation, TransportMode.RECIPIENT_TRANSPORT, null);
        saveOrConflict(assignment);
        audit(userId, "PICKUP_SELF_COLLECTION", assignment.getId(),
                "reservation=" + reservationId + ", mode=RECIPIENT_TRANSPORT");
        notificationService.pickupAssigned(NotificationService.Subject.of(reservation, assignment), userId, true);
        log.info("User id={} will collect reservation id={} themselves", userId, reservationId);
        return toView(assignment, actor);
    }

    private void saveOrConflict(PickupAssignment assignment) {
        try {
            assignments.saveAndFlush(assignment);
        } catch (DataIntegrityViolationException e) {
            // the partial unique index (one open assignment per reservation) said no; everything rolls back
            throw alreadyTaken();
        }
    }

    private static void requireTaskOpen(DonationReservation reservation, Instant now) {
        if (reservation.getStatus() != ReservationStatus.ACTIVE
                || reservation.getDonation().getStatus() != DonationStatus.RESERVED) {
            throw new PickupConflictException(Reason.NOT_AVAILABLE, "This pickup is no longer available.");
        }
        if (!reservation.getDonation().getPickupDeadline().isAfter(now)) {
            throw new PickupConflictException(Reason.DEADLINE_PASSED, "The pickup deadline for this food has passed.");
        }
    }

    private static PickupConflictException alreadyTaken() {
        return new PickupConflictException(Reason.ALREADY_TAKEN, "Sorry, this pickup has just been taken by someone else.");
    }

    // ---------- moving the food ----------

    /** The carrier has collected the food from the donor. The donation becomes PICKED_UP. */
    @PreAuthorize("hasAnyRole('VOLUNTEER','RECIPIENT')")
    @Transactional
    public PickupView markPickedUp(Long actorId, Long assignmentId) {
        Locked l = lock(requireActiveUser(actorId), assignmentId);
        requireCarrier(l.actor(), l.assignment());
        AssignmentTransitions.require(l.assignment().getStatus(), AssignmentStatus.PICKED_UP);
        DonationTransitions.require(DonationStatus.RESERVED, DonationStatus.PICKED_UP);
        Instant now = clock.instant();
        requireTaskOpen(l.reservation(), now);

        Long donationId = l.reservation().getDonation().getId();
        NotificationService.Subject subject = NotificationService.Subject.of(l.reservation(), l.assignment());
        l.assignment().recordPickedUp(now);
        // flushes the assignment, then moves the donation only if it is still RESERVED
        if (donations.transition(donationId, DonationStatus.RESERVED, DonationStatus.PICKED_UP, now) != 1) {
            throw new PickupConflictException(Reason.NOT_AVAILABLE, "This pickup is no longer available.");
        }
        audit(actorId, "PICKUP_PICKED_UP", assignmentId, "donation=" + donationId + ", RESERVED -> PICKED_UP");
        notificationService.pickedUp(subject, actorId);
        log.info("User id={} picked up for assignment id={}", actorId, assignmentId);
        return viewOf(assignmentId, l.actor());
    }

    /**
     * Cancels an assignment before the food has been collected, so the pickup goes back to the volunteers' board.
     * The carrier may leave a reason out; the recipient, donor and admin must give one.
     */
    @PreAuthorize("hasAnyRole('VOLUNTEER','RECIPIENT','DONOR','ADMIN')")
    @Transactional
    public PickupView cancel(Long actorId, Long assignmentId, String reason) {
        Locked l = lock(requireActiveUser(actorId), assignmentId);
        PickupAssignment a = l.assignment();
        requireParty(l.actor(), a);
        if (a.getStatus() == AssignmentStatus.CANCELLED && a.getClosedBy() != null
                && a.getClosedBy().getId().equals(actorId)) {
            return toView(a, l.actor()); // the same person pressed the button twice
        }
        AssignmentTransitions.require(a.getStatus(), AssignmentStatus.CANCELLED);
        boolean carrier = isCarrier(l.actor(), a);
        String cleaned = cleanReason(reason, !carrier,
                a.getTransportMode() == TransportMode.VOLUNTEER ? "The volunteer withdrew" : "The recipient will not collect it");

        a.recordClosed(AssignmentStatus.CANCELLED, clock.instant(), cleaned, l.actor());
        assignments.saveAndFlush(a);
        locations.delete(assignmentId); // the volunteer's position is not kept once the pickup has ended
        audit(actorId, "PICKUP_CANCELLED", assignmentId, "by " + l.actor().getRole() + ", back on the board");
        notificationService.pickupCancelled(NotificationService.Subject.of(l.reservation(), a), actorId, l.actor().getRole());
        log.info("User id={} ({}) cancelled assignment id={}", actorId, l.actor().getRole(), assignmentId);
        return toView(a, l.actor());
    }

    /**
     * The pickup or delivery did not work out. Before the food was collected the reservation stays and the pickup
     * goes back to the board. After the food was collected it could not be delivered, so the reservation closes
     * and the donation ends as EXPIRED. A reason is always required.
     */
    @PreAuthorize("hasAnyRole('VOLUNTEER','RECIPIENT','ADMIN')")
    @Transactional
    public PickupView fail(Long actorId, Long assignmentId, String reason) {
        Locked l = lock(requireActiveUser(actorId), assignmentId);
        PickupAssignment a = l.assignment();
        if (!isCarrier(l.actor(), a) && l.actor().getRole() != Role.ADMIN) {
            throw new AccessDeniedException("Only the person collecting the food can mark it as failed");
        }
        if (a.getStatus() == AssignmentStatus.FAILED && a.getClosedBy() != null
                && a.getClosedBy().getId().equals(actorId)) {
            return toView(a, l.actor());
        }
        AssignmentTransitions.require(a.getStatus(), AssignmentStatus.FAILED);
        String cleaned = cleanReason(reason, true, null);
        Instant now = clock.instant();

        boolean afterPickup = a.getStatus() == AssignmentStatus.PICKED_UP;
        Long donationId = l.reservation().getDonation().getId();
        NotificationService.Subject subject = NotificationService.Subject.of(l.reservation(), a);
        a.recordClosed(AssignmentStatus.FAILED, now, cleaned, l.actor());
        if (afterPickup) {
            DonationTransitions.require(DonationStatus.PICKED_UP, DonationStatus.EXPIRED);
            l.reservation().close(ReservationStatus.CANCELLED, l.actor(), now,
                    truncate("Delivery failed: " + cleaned));
            if (donations.transition(donationId, DonationStatus.PICKED_UP, DonationStatus.EXPIRED, now) != 1) {
                throw new PickupConflictException(Reason.INVALID_STATE, "This donation is not on its way any more.");
            }
        } else {
            assignments.saveAndFlush(a);
        }
        locations.delete(assignmentId);
        audit(actorId, "PICKUP_FAILED", assignmentId, "by " + l.actor().getRole()
                + (afterPickup ? ", after pickup: reservation closed, PICKED_UP -> EXPIRED" : ", before pickup: back on the board"));
        notificationService.pickupFailed(subject, actorId, afterPickup);
        log.info("User id={} marked assignment id={} as failed (afterPickup={})", actorId, assignmentId, afterPickup);
        return viewOf(assignmentId, l.actor());
    }

    // ---------- delivery handover ----------

    /**
     * Makes a one-time delivery code for the volunteer who has collected the food. Any earlier unused code for the
     * same pickup stops working. The returned code is the only time the token is visible.
     *
     * @param fallbackBaseUrl used for the link when no public base URL is configured
     */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional
    public HandoverCode createHandoverCode(Long actorId, Long assignmentId, String fallbackBaseUrl) {
        Locked l = lock(requireActiveUser(actorId), assignmentId);
        PickupAssignment a = l.assignment();
        requireCarrier(l.actor(), a);
        if (a.getTransportMode() != TransportMode.VOLUNTEER) {
            throw new PickupConflictException(Reason.INVALID_STATE, "Only volunteer pickups use a handover code.");
        }
        if (a.getStatus() != AssignmentStatus.PICKED_UP) {
            throw new PickupConflictException(Reason.INVALID_STATE,
                    "A handover code can be made once you have picked up the food, and until it is delivered.");
        }
        Instant now = clock.instant();
        tokens.revokeLive(assignmentId, now);

        String token = HandoverTokens.newToken();
        Instant expires = now.plus(Duration.ofMinutes(properties.handoverCodeMinutes()));
        tokens.saveAndFlush(new HandoverToken(a, HandoverTokens.hash(token), l.actor(), expires));

        String base = properties.publicBaseUrl().isBlank() ? fallbackBaseUrl : properties.publicBaseUrl();
        String link = base.replaceAll("/+$", "") + "/recipient/handover#" + token; // after "#": a browser never sends it to the server, so it stays out of access logs
        audit(actorId, "HANDOVER_CODE_CREATED", assignmentId, "valid for " + properties.handoverCodeMinutes() + " minutes");
        return new HandoverCode(link, qrCodes.toPngDataUri(link), local(expires));
    }

    /** What the receiving organization sees after scanning a code. Nothing is changed. */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public HandoverPreview previewHandover(Long userId, String token) {
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        HandoverToken stored = tokens.findByTokenHash(hashOrReject(token))
                .orElseThrow(PickupService::invalidToken);
        PickupAssignment a = stored.getAssignment();
        DonationReservation r = a.getReservation();
        if (!r.getRecipientOrganization().getId().equals(organization.getId())) {
            throw invalidToken(); // do not reveal that the code exists for another organization
        }
        requireUsable(stored, a, r, clock.instant());
        FoodDonation d = r.getDonation();
        Organization donorOrganization = d.getDonorOrganization();
        return new HandoverPreview(a.getId(), d.getTitle(), d.getQuantity(), d.getUnit(),
                donorOrganization != null ? donorOrganization.getName() : "Individual donor",
                a.getVolunteer() != null ? a.getVolunteer().getDisplayName() : null,
                local(a.getPickedUpAt()), local(stored.getExpiresAt()));
    }

    /**
     * The receiving organization confirms the handover with the volunteer's code and says how much it received.
     * The code works once. The assignment becomes DELIVERED, the reservation FULFILLED and the donation COMPLETED.
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional
    public PickupView confirmHandover(Long userId, String token, BigDecimal receivedQuantity, String notes) {
        User actor = requireActiveUser(userId);
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        HandoverTokenRepository.TokenRef ref = tokens.findRefByHash(hashOrReject(token))
                .orElseThrow(PickupService::invalidToken);

        // lock in the usual order; the token row last, so a code scanned twice at once is used only once
        Locked l = lock(actor, ref.getAssignmentId());
        HandoverToken stored = tokens.lockById(ref.getId()).orElseThrow(PickupService::invalidToken);
        if (!l.reservation().getRecipientOrganization().getId().equals(organization.getId())) {
            throw invalidToken();
        }
        Instant now = clock.instant();
        requireUsable(stored, l.assignment(), l.reservation(), now);
        BigDecimal quantity = validQuantity(receivedQuantity, l.reservation().getDonation().getQuantity());

        stored.markUsed(actor, now);
        return complete(l, quantity, notes, now, "HANDOVER_CONFIRMED");
    }

    /** When the recipient collected the food itself, it confirms the delivery directly (no code is needed). */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional
    public PickupView confirmSelfDelivery(Long userId, Long assignmentId, BigDecimal receivedQuantity, String notes) {
        Locked l = lock(requireActiveUser(userId), assignmentId);
        requireCarrier(l.actor(), l.assignment());
        if (l.assignment().getTransportMode() != TransportMode.RECIPIENT_TRANSPORT) {
            throw new AccessDeniedException("A volunteer delivery is confirmed with the volunteer's code");
        }
        if (l.assignment().getStatus() != AssignmentStatus.PICKED_UP) {
            AssignmentTransitions.require(l.assignment().getStatus(), AssignmentStatus.DELIVERED);
        }
        BigDecimal quantity = validQuantity(receivedQuantity, l.reservation().getDonation().getQuantity());
        return complete(l, quantity, notes, clock.instant(), "DELIVERY_CONFIRMED_SELF");
    }

    private PickupView complete(Locked l, BigDecimal quantity, String notes, Instant now, String auditAction) {
        PickupAssignment a = l.assignment();
        AssignmentTransitions.require(a.getStatus(), AssignmentStatus.DELIVERED);
        DonationTransitions.require(DonationStatus.PICKED_UP, DonationStatus.COMPLETED);
        Long assignmentId = a.getId();
        Long donationId = l.reservation().getDonation().getId();
        NotificationService.Subject subject = NotificationService.Subject.of(l.reservation(), a);
        String unitLabel = l.reservation().getDonation().getUnit().getLabel();

        a.recordDelivered(now);
        l.reservation().close(ReservationStatus.FULFILLED, l.actor(), now, null);
        DeliveryConfirmation confirmation = new DeliveryConfirmation(a);
        confirmation.confirm(quantity, l.actor(), now);
        confirmation.setNotes(blankToNull(notes));
        deliveries.save(confirmation);
        if (donations.transition(donationId, DonationStatus.PICKED_UP, DonationStatus.COMPLETED, now) != 1) {
            throw new PickupConflictException(Reason.INVALID_STATE, "This donation is not on its way any more.");
        }
        locations.delete(assignmentId);
        audit(l.actor().getId(), auditAction, assignmentId,
                "donation=" + donationId + ", received=" + quantity.toPlainString() + ", PICKED_UP -> COMPLETED");
        notificationService.delivered(subject, l.actor().getId(), quantity, unitLabel);
        log.info("User id={} confirmed delivery for assignment id={}", l.actor().getId(), assignmentId);
        return viewOf(assignmentId, l.actor());
    }

    private void requireUsable(HandoverToken stored, PickupAssignment a, DonationReservation r, Instant now) {
        if (stored.getUsedAt() != null) {
            throw new PickupConflictException(Reason.TOKEN_USED, "This handover code was already used.");
        }
        if (stored.getRevokedAt() != null) {
            throw new PickupConflictException(Reason.TOKEN_INVALID,
                    "This code was replaced by a newer one. Ask the volunteer to show their latest code.");
        }
        if (stored.isExpiredAt(now)) {
            throw new PickupConflictException(Reason.TOKEN_EXPIRED,
                    "This handover code has expired. Ask the volunteer to make a new one.");
        }
        if (a.getStatus() != AssignmentStatus.PICKED_UP || r.getStatus() != ReservationStatus.ACTIVE) {
            throw new PickupConflictException(Reason.INVALID_STATE, "This delivery is no longer on its way.");
        }
    }

    private static String hashOrReject(String token) {
        if (!HandoverTokens.hasValidShape(token)) {
            throw invalidToken();
        }
        return HandoverTokens.hash(token);
    }

    private static PickupConflictException invalidToken() {
        return new PickupConflictException(Reason.TOKEN_INVALID, "This handover code is not valid for your organization.");
    }

    private static BigDecimal validQuantity(BigDecimal received, BigDecimal listed) {
        if (received == null || received.signum() <= 0) {
            throw new PickupConflictException(Reason.INVALID_QUANTITY, "Enter the quantity you received (more than zero).");
        }
        if (received.stripTrailingZeros().scale() > 3) {
            throw new PickupConflictException(Reason.INVALID_QUANTITY, "The quantity can have at most 3 decimal places.");
        }
        if (received.compareTo(listed) > 0) {
            throw new PickupConflictException(Reason.INVALID_QUANTITY,
                    "You cannot receive more than was listed (" + listed.stripTrailingZeros().toPlainString() + ").");
        }
        return received.setScale(3, RoundingMode.HALF_UP); // exact: more than 3 decimals was rejected above
    }

    // ---------- queries ----------

    /** Pickups waiting for a volunteer, most urgent first. Only cities are shown. */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional(readOnly = true)
    public Page<PickupTaskView> openTasks(Long volunteerId, int page, int size) {
        requireVolunteer(volunteerId);
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50));
        return reservations.findOpenPickupTasks(clock.instant(), ReservationStatus.ACTIVE, DonationStatus.RESERVED,
                OPEN, request).map(this::toTask);
    }

    /** The volunteer's own pickups, open ones first, then history (newest first). */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional(readOnly = true)
    public List<PickupView> myPickups(Long volunteerId) {
        User volunteer = requireVolunteer(volunteerId);
        return assignments.findByVolunteerId(volunteerId, PageRequest.of(0, 100)).stream()
                .sorted(Comparator.comparing((PickupAssignment a) -> !AssignmentTransitions.isOpen(a.getStatus()))
                        .thenComparing(PickupAssignment::getAssignedAt, Comparator.reverseOrder()))
                .map(a -> toView(a, volunteer)).toList();
    }

    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional(readOnly = true)
    public long activeCount(Long volunteerId) {
        requireVolunteer(volunteerId);
        return assignments.countByVolunteerIdAndStatusIn(volunteerId, OPEN);
    }

    /** One pickup, for its carrier, the reserving organization, the donor or an admin. */
    @PreAuthorize("hasAnyRole('VOLUNTEER','RECIPIENT','DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public PickupView get(Long actorId, Long assignmentId) {
        User actor = requireActiveUser(actorId);
        PickupAssignment a = assignments.findById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));
        requireParty(actor, a);
        return toView(a, actor);
    }

    /** Every pickup of a reservation, oldest first, for the reserving organization, the donor or an admin. */
    @PreAuthorize("hasAnyRole('RECIPIENT','DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public List<PickupView> forReservation(Long actorId, Long reservationId) {
        User actor = requireActiveUser(actorId);
        DonationReservation reservation = reservations.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found"));
        requireReservationParty(actor, reservation);
        return assignments.findByReservationIdOrderByAssignedAtAsc(reservationId).stream()
                .map(a -> toView(a, actor)).toList();
    }

    /** Every pickup of a donation across its reservations, oldest first. Owner or admin only. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public List<PickupView> forDonation(Long actorId, Long donationId) {
        User actor = requireActiveUser(actorId);
        FoodDonation donation = donations.findById(donationId)
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        if (actor.getRole() != Role.ADMIN && !donation.getDonor().getId().equals(actorId)) {
            throw new AccessDeniedException("Not your donation");
        }
        return assignments.findByReservationDonationIdOrderByAssignedAtAsc(donationId).stream()
                .map(a -> toView(a, actor)).toList();
    }

    // ---------- helpers ----------

    /** The rows a change works on, locked. */
    private record Locked(User actor, DonationReservation reservation, PickupAssignment assignment) {
    }

    /**
     * Locks the reservation, then the assignment (always in this order, so two requests cannot deadlock) and
     * returns them freshly read. The assignment is not loaded before its lock is taken.
     */
    private Locked lock(User actor, Long assignmentId) {
        Long reservationId = assignments.findReservationIdById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));
        DonationReservation reservation = reservations.lockById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));
        PickupAssignment assignment = assignments.lockById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));
        return new Locked(actor, reservation, assignment);
    }

    private PickupView viewOf(Long assignmentId, User viewer) {
        // the conditional updates cleared the persistence context, so read the assignment again
        return toView(assignments.findById(assignmentId).orElseThrow(), viewer);
    }

    private User requireActiveUser(Long userId) {
        return users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
    }

    private User requireVolunteer(Long userId) {
        User user = requireActiveUser(userId);
        if (user.getRole() != Role.VOLUNTEER) {
            throw new AccessDeniedException("Only volunteers can take pickups");
        }
        return user;
    }

    private static boolean sameOrganization(User user, Organization organization) {
        return user.getOrganization() != null && organization != null
                && user.getOrganization().getId().equals(organization.getId());
    }

    /** The carrier moves the food: the assigned volunteer, or the reserving organization when it collects itself. */
    private static boolean isCarrier(User actor, PickupAssignment a) {
        return switch (a.getTransportMode()) {
            case VOLUNTEER -> actor.getRole() == Role.VOLUNTEER && a.getVolunteer() != null
                    && a.getVolunteer().getId().equals(actor.getId());
            case RECIPIENT_TRANSPORT -> actor.getRole() == Role.RECIPIENT
                    && sameOrganization(actor, a.getReservation().getRecipientOrganization());
            case DONOR_DELIVERY -> false; // not offered yet
        };
    }

    private static boolean isRecipientParty(User actor, DonationReservation r) {
        return actor.getRole() == Role.RECIPIENT && sameOrganization(actor, r.getRecipientOrganization());
    }

    private static boolean isDonorParty(User actor, DonationReservation r) {
        return actor.getRole() == Role.DONOR && r.getDonation().getDonor().getId().equals(actor.getId());
    }

    private static void requireCarrier(User actor, PickupAssignment a) {
        if (!isCarrier(actor, a)) {
            throw new AccessDeniedException("Only the person collecting the food can do this");
        }
    }

    private static void requireParty(User actor, PickupAssignment a) {
        if (!isCarrier(actor, a) && !partyOfReservation(actor, a.getReservation())) {
            throw new AccessDeniedException("Not a party to this pickup");
        }
    }

    private static boolean partyOfReservation(User actor, DonationReservation r) {
        return actor.getRole() == Role.ADMIN || isRecipientParty(actor, r) || isDonorParty(actor, r);
    }

    private static void requireReservationParty(User actor, DonationReservation r) {
        if (!partyOfReservation(actor, r)) {
            throw new AccessDeniedException("Not a party to this reservation");
        }
    }

    private static String cleanReason(String reason, boolean required, String defaultText) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() > MAX_TEXT) {
            throw new PickupConflictException(Reason.INVALID_REASON,
                    "The reason can have at most " + MAX_TEXT + " characters.");
        }
        if (trimmed.isEmpty()) {
            if (required || defaultText == null) {
                throw new PickupConflictException(Reason.INVALID_REASON, "Please give a reason.");
            }
            return defaultText;
        }
        return trimmed;
    }

    private static String truncate(String text) {
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }

    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > MAX_TEXT) {
            throw new PickupConflictException(Reason.INVALID_REASON, "Notes can have at most " + MAX_TEXT + " characters.");
        }
        return trimmed;
    }

    private void audit(Long actorId, String action, Long assignmentId, String details) {
        auditLogs.save(new AuditLog(users.getReferenceById(actorId), action, "PickupAssignment", assignmentId, details));
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }

    private PickupTaskView toTask(DonationReservation r) {
        FoodDonation d = r.getDonation();
        return new PickupTaskView(r.getId(), d.getTitle(), d.getFoodCategory(), d.getQuantity(), d.getUnit(),
                d.getStorageRequirement(), d.getHandlingNotes(), d.getAllergenInfo(), local(d.getPickupDeadline()),
                d.getPickupCity(), r.getRecipientOrganization().getName(), r.getRecipientOrganization().getCity());
    }

    /** The pickup as this viewer may see it: addresses and phones only for the people who need them. */
    private PickupView toView(PickupAssignment a, User viewer) {
        DonationReservation r = a.getReservation();
        FoodDonation d = r.getDonation();
        Organization recipient = r.getRecipientOrganization();
        Organization donorOrganization = d.getDonorOrganization();
        AssignmentStatus status = a.getStatus();
        boolean open = AssignmentTransitions.isOpen(status);
        boolean carrier = isCarrier(viewer, a);
        boolean recipientParty = isRecipientParty(viewer, r);
        boolean donorParty = isDonorParty(viewer, r);
        boolean admin = viewer.getRole() == Role.ADMIN;

        boolean pickupAddress = (carrier && open) || donorParty || admin
                || (recipientParty && (open || status == AssignmentStatus.DELIVERED));
        boolean deliveryAddress = (carrier && open) || recipientParty || admin;
        boolean donorPhone = ((carrier || recipientParty) && open) || admin;
        boolean recipientPhone = ((carrier && open) || donorParty || admin);
        boolean deadlineAhead = d.getPickupDeadline().isAfter(clock.instant());

        BigDecimal delivered = deliveries.findByAssignmentId(a.getId())
                .map(DeliveryConfirmation::getDeliveredQuantity).orElse(null);
        TransportMode mode = a.getTransportMode();
        return new PickupView(a.getId(), r.getId(), d.getId(), d.getTitle(), status, mode, open,
                a.getVolunteer() != null ? a.getVolunteer().getDisplayName() : null,
                local(a.getAssignedAt()), local(a.getPickedUpAt()), local(a.getDeliveredAt()), local(a.getClosedAt()),
                a.getClosedBy() != null ? a.getClosedBy().getDisplayName() : null, a.getClosedReason(),
                d.getFoodCategory(), d.getQuantity(), d.getUnit(), d.getStorageRequirement(), d.getHandlingNotes(),
                d.getAllergenInfo(), local(d.getPickupDeadline()),
                donorOrganization != null ? donorOrganization.getName() : "Individual donor",
                donorPhone && donorOrganization != null ? donorOrganization.getContactPhone() : null,
                pickupAddress ? d.getPickupAddressLine() : null, d.getPickupCity(),
                pickupAddress ? d.getPickupPostalCode() : null,
                recipient.getName(), recipientPhone ? recipient.getContactPhone() : null,
                deliveryAddress ? recipient.getAddressLine() : null, recipient.getCity(),
                deliveryAddress ? recipient.getPostalCode() : null,
                delivered,
                carrier && status == AssignmentStatus.ASSIGNED && d.getStatus() == DonationStatus.RESERVED && deadlineAhead,
                (carrier || admin) && open,
                status == AssignmentStatus.ASSIGNED && (carrier || recipientParty || donorParty || admin),
                carrier && mode == TransportMode.VOLUNTEER && status == AssignmentStatus.PICKED_UP,
                carrier && mode == TransportMode.RECIPIENT_TRANSPORT && status == AssignmentStatus.PICKED_UP);
    }
}
