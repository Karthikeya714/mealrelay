package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.config.ReservationProperties;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.exception.ReservationConflictException.Reason;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.service.matching.MatchEvaluation;
import com.mealrelay.service.matching.MatchScorer;
import com.mealrelay.service.matching.RecipientProfile;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reserving a donation and releasing a reservation. See docs/reservations.md for the full rules.
 *
 * <p><b>Concurrency strategy.</b> The browser's view of a donation is never trusted. Inside one
 * transaction the service (1) locks the recipient organization's row, so that organization's own
 * reservations run one at a time and its limit is exact; (2) re-reads the donation and re-checks status,
 * deadline and suitability; (3) claims the donation with a single conditional {@code UPDATE ... WHERE
 * status = 'AVAILABLE' AND deadline > now AND version = ?}. PostgreSQL locks the row for that update, so
 * a competing claim waits, then finds the row no longer matches and changes nothing; exactly one claim
 * can succeed. (4) The reservation row is inserted in the same transaction. As a last line of defence the
 * database has a partial unique index allowing only one ACTIVE reservation per donation. Nothing relies on
 * Java locks or on the browser's buttons.
 *
 * <p>Releasing a reservation locks the reservation row ({@code SELECT ... FOR UPDATE}) so two releases
 * of the same reservation happen one after the other.
 */
@Service
public class ReservationService {

    private static final Logger log = LoggerFactory.getLogger(ReservationService.class);
    private static final int MAX_REASON_LENGTH = 500;
    private static final EnumSet<AssignmentStatus> OPEN_ASSIGNMENTS =
            EnumSet.of(AssignmentStatus.ASSIGNED, AssignmentStatus.PICKED_UP);

    private final DonationReservationRepository reservations;
    private final FoodDonationRepository donations;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final PickupAssignmentRepository assignments;
    private final AuditLogRepository auditLogs;
    private final RecipientEligibilityService eligibility;
    private final MatchScorer scorer;
    private final ReservationProperties properties;
    private final NotificationService notificationService;
    private final Clock clock;
    private final ZoneId zone;

    public ReservationService(DonationReservationRepository reservations, FoodDonationRepository donations,
                              UserRepository users, OrganizationRepository organizations,
                              PickupAssignmentRepository assignments, AuditLogRepository auditLogs,
                              RecipientEligibilityService eligibility, MatchScorer scorer,
                              ReservationProperties properties, NotificationService notificationService,
                              Clock clock, AppProperties appProperties) {
        this.notificationService = notificationService;
        this.reservations = reservations;
        this.donations = donations;
        this.users = users;
        this.organizations = organizations;
        this.assignments = assignments;
        this.auditLogs = auditLogs;
        this.eligibility = eligibility;
        this.scorer = scorer;
        this.properties = properties;
        this.clock = clock;
        this.zone = appProperties.timeZone();
    }

    // ---------- reserve ----------

    /**
     * Reserves a donation for the acting recipient's organization. Asking again for a donation the
     * organization already holds returns the existing reservation (a double click or retry is harmless).
     *
     * @throws com.mealrelay.exception.OrganizationNotVerifiedException unless the organization is verified
     * @throws ResourceNotFoundException                                if the donation does not exist or is only a draft
     * @throws ReservationConflictException                             if it cannot be reserved (see {@link Reason})
     */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional
    public ReservationView reserve(Long userId, Long donationId) {
        Organization organization = eligibility.requireVerifiedRecipient(userId);
        Long organizationId = organization.getId();
        RecipientProfile profile = RecipientProfile.from(organization);

        // 1. one reservation at a time per organization, so the limit below cannot be beaten by a race
        organizations.lockById(organizationId);
        Instant now = clock.instant();

        Optional<DonationReservation> held = reservations.findByDonationIdAndStatus(donationId, ReservationStatus.ACTIVE);
        if (held.isPresent()) {
            if (held.get().getRecipientOrganization().getId().equals(organizationId)) {
                return toView(held.get(), Role.RECIPIENT);
            }
            throw alreadyReserved();
        }

        // 2. re-validate everything from the database; nothing from the browser is trusted
        FoodDonation donation = donations.findById(donationId)
                .filter(d -> d.getStatus() != DonationStatus.DRAFT && d.getDonor().isEnabled())
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        requireOpenForReservation(donation, now);
        MatchEvaluation suitability = scorer.evaluate(profile, donation, now, null, null);
        if (!suitability.eligible()) {
            throw new ReservationConflictException(Reason.NOT_ELIGIBLE,
                    "This donation does not suit your organization: " + suitability.exclusionReason() + ".");
        }
        if (reservations.countByRecipientOrganizationIdAndStatus(organizationId, ReservationStatus.ACTIVE)
                >= properties.maxActivePerOrganization()) {
            throw new ReservationConflictException(Reason.LIMIT_REACHED, "Your organization already holds "
                    + properties.maxActivePerOrganization() + " active reservations. Release one before reserving more.");
        }

        // plain values for the notification, read now because the claim below clears the persistence context
        NotificationService.Subject subject = new NotificationService.Subject(donationId, donation.getTitle(),
                donation.getDonor().getId(), null, organizationId, organization.getName(), null, null, null);

        // 3. the atomic claim: only one concurrent caller can change the row from AVAILABLE
        if (donations.claimIfAvailable(donationId, donation.getVersion(), now) != 1) {
            throw explainFailedClaim(donationId, now);
        }

        // 4. the reservation row, in the same transaction (the claim cleared the persistence context)
        DonationReservation reservation = new DonationReservation(donations.getReferenceById(donationId),
                organizations.getReferenceById(organizationId), users.getReferenceById(userId));
        try {
            reservations.saveAndFlush(reservation);
        } catch (DataIntegrityViolationException e) {
            // the partial unique index (one ACTIVE reservation per donation) said no; the whole claim rolls back
            throw alreadyReserved();
        }
        audit(userId, "RESERVATION_CREATED", reservation.getId(),
                "donation=" + donationId + ", organization=" + organizationId + ", AVAILABLE -> RESERVED");
        notificationService.reservationCreated(subject, userId);
        log.info("User id={} reserved donation id={} for organization id={}", userId, donationId, organizationId);
        return toView(reservations.findById(reservation.getId()).orElseThrow(), Role.RECIPIENT);
    }

    private void requireOpenForReservation(FoodDonation donation, Instant now) {
        if (donation.getStatus() == DonationStatus.RESERVED) {
            throw alreadyReserved();
        }
        if (donation.getStatus() != DonationStatus.AVAILABLE) {
            throw new ReservationConflictException(Reason.NO_LONGER_AVAILABLE,
                    "This donation is no longer available.");
        }
        if (!donation.getPickupDeadline().isAfter(now)) {
            throw new ReservationConflictException(Reason.DEADLINE_PASSED,
                    "The pickup deadline for this donation has passed.");
        }
    }

    /** The conditional update matched nothing; look again to tell the person why. */
    private ReservationConflictException explainFailedClaim(Long donationId, Instant now) {
        FoodDonation current = donations.findById(donationId).orElse(null);
        if (current == null) {
            return new ReservationConflictException(Reason.NO_LONGER_AVAILABLE, "This donation is no longer available.");
        }
        if (current.getStatus() == DonationStatus.RESERVED) {
            return alreadyReserved();
        }
        if (current.getStatus() != DonationStatus.AVAILABLE) {
            return new ReservationConflictException(Reason.NO_LONGER_AVAILABLE, "This donation is no longer available.");
        }
        if (!current.getPickupDeadline().isAfter(now)) {
            return new ReservationConflictException(Reason.DEADLINE_PASSED, "The pickup deadline for this donation has passed.");
        }
        return new ReservationConflictException(Reason.CHANGED,
                "The donor just changed this donation. Please review it and try again.");
    }

    private static ReservationConflictException alreadyReserved() {
        return new ReservationConflictException(Reason.ALREADY_RESERVED,
                "Sorry, this donation has just been reserved by another organization.");
    }

    // ---------- cancel / release ----------

    /**
     * Closes an ACTIVE reservation. The reserving organization, the donor who owns the donation, or an
     * admin may do it. The donation goes back to AVAILABLE, or to EXPIRED if its deadline has passed.
     * Recipients may leave the reason empty; donors and admins must give one.
     *
     * @throws AccessDeniedException        if the actor is not one of the three parties
     * @throws ReservationConflictException if the reservation is closed, a pickup is arranged, or the reason is invalid
     */
    @PreAuthorize("hasAnyRole('RECIPIENT','DONOR','ADMIN')")
    @Transactional
    public ReservationView cancel(Long actorId, Long reservationId, String reason) {
        User actor = requireActiveUser(actorId);
        DonationReservation reservation = reservations.lockById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found"));
        requireParty(actor, reservation);

        if (reservation.getStatus() != ReservationStatus.ACTIVE) {
            if (reservation.getStatus() == ReservationStatus.CANCELLED && reservation.getClosedBy() != null
                    && reservation.getClosedBy().getId().equals(actorId)) {
                return toView(reservation, actor.getRole()); // the same person pressed the button twice
            }
            throw new ReservationConflictException(Reason.ALREADY_CLOSED, "This reservation is already closed.");
        }
        String cleanReason = cleanReason(actor, reason);
        // locked after the reservation (the order PickupService uses too). A pickup that has not collected the food
        // yet is cancelled together with the reservation; once the food is on the road the reservation stays.
        List<PickupAssignment> openPickups = assignments.lockOpenByReservationId(reservationId, OPEN_ASSIGNMENTS);
        if (openPickups.stream().anyMatch(p -> p.getStatus() == AssignmentStatus.PICKED_UP)) {
            throw new ReservationConflictException(Reason.PICKUP_ARRANGED,
                    "The food has already been picked up, so this reservation cannot be released.");
        }
        FoodDonation donation = reservation.getDonation();
        if (donation.getStatus() != DonationStatus.RESERVED) {
            throw new ReservationConflictException(Reason.NOT_RESERVED, "This donation is not reserved any more.");
        }
        // plain values for the notifications, read now because the update below clears the persistence context
        NotificationService.Subject subject = NotificationService.Subject.of(reservation,
                openPickups.isEmpty() ? null : openPickups.get(0));

        Instant now = clock.instant();
        DonationStatus target = donation.getPickupDeadline().isAfter(now) ? DonationStatus.AVAILABLE : DonationStatus.EXPIRED;
        DonationTransitions.require(DonationStatus.RESERVED, target);
        Long donationId = donation.getId();

        reservation.close(ReservationStatus.CANCELLED, actor, now, cleanReason);
        for (PickupAssignment pickup : openPickups) {
            pickup.recordClosed(AssignmentStatus.CANCELLED, now, "The reservation was released", actor);
            auditLogs.save(new AuditLog(actor, "PICKUP_CANCELLED", "PickupAssignment", pickup.getId(),
                    "reservation " + reservationId + " released by " + actor.getRole()));
        }
        // flushes the closed reservation, then moves the donation only if it is still RESERVED
        if (donations.releaseIfReserved(donationId, target, now) != 1) {
            throw new ReservationConflictException(Reason.NOT_RESERVED, "This donation is not reserved any more.");
        }
        audit(actorId, "RESERVATION_CANCELLED", reservationId,
                "by " + actor.getRole() + ", donation=" + donationId + ", RESERVED -> " + target);
        notificationService.reservationReleased(subject, actorId, actor.getRole(), target == DonationStatus.EXPIRED,
                !openPickups.isEmpty());
        log.info("User id={} ({}) closed reservation id={}, donation id={} is now {}",
                actorId, actor.getRole(), reservationId, donationId, target);
        return toView(reservations.findById(reservationId).orElseThrow(), actor.getRole());
    }

    private String cleanReason(User actor, String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new ReservationConflictException(Reason.INVALID_REASON,
                    "The reason can have at most " + MAX_REASON_LENGTH + " characters.");
        }
        if (trimmed.isEmpty()) {
            if (actor.getRole() == Role.RECIPIENT) {
                return "Released by the recipient";
            }
            throw new ReservationConflictException(Reason.INVALID_REASON, "Please give a reason for releasing the reservation.");
        }
        return trimmed;
    }

    // ---------- queries ----------

    /** The acting recipient organization's reservations, newest first (history included). */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public Page<ReservationView> listForRecipient(Long userId, int page, int size) {
        Organization organization = requireOwnRecipientOrganization(userId);
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50),
                Sort.by(Sort.Order.desc("reservedAt"), Sort.Order.desc("id")));
        return reservations.findByRecipientOrganizationId(organization.getId(), request)
                .map(r -> toView(r, Role.RECIPIENT));
    }

    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public long activeCount(Long userId) {
        Organization organization = requireOwnRecipientOrganization(userId);
        return reservations.countByRecipientOrganizationIdAndStatus(organization.getId(), ReservationStatus.ACTIVE);
    }

    /** One reservation, for the reserving organization, the donation's donor or an admin only. */
    @PreAuthorize("hasAnyRole('RECIPIENT','DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public ReservationView get(Long actorId, Long reservationId) {
        User actor = requireActiveUser(actorId);
        DonationReservation reservation = reservations.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found"));
        requireParty(actor, reservation);
        return toView(reservation, actor.getRole());
    }

    /** Every reservation ever made on a donation, oldest first. Owner or admin only. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public List<ReservationView> historyForDonation(Long actorId, Long donationId) {
        User actor = requireActiveUser(actorId);
        FoodDonation donation = donations.findById(donationId)
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        if (actor.getRole() != Role.ADMIN && !donation.getDonor().getId().equals(actorId)) {
            throw new AccessDeniedException("Not your donation");
        }
        return reservations.findByDonationIdOrderByReservedAtAsc(donationId).stream()
                .map(r -> toView(r, actor.getRole())).toList();
    }

    // ---------- helpers ----------

    private User requireActiveUser(Long userId) {
        return users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
    }

    private Organization requireOwnRecipientOrganization(Long userId) {
        User user = requireActiveUser(userId);
        if (user.getRole() != Role.RECIPIENT || user.getOrganization() == null) {
            throw new AccessDeniedException("Only recipient organizations have reservations");
        }
        return user.getOrganization();
    }

    /** The three parties to a reservation: the reserving organization, the donor who owns the food, an admin. */
    private void requireParty(User actor, DonationReservation reservation) {
        boolean party = switch (actor.getRole()) {
            case ADMIN -> true;
            case DONOR -> reservation.getDonation().getDonor().getId().equals(actor.getId());
            case RECIPIENT -> actor.getOrganization() != null
                    && actor.getOrganization().getId().equals(reservation.getRecipientOrganization().getId());
            case VOLUNTEER -> false;
        };
        if (!party) {
            throw new AccessDeniedException("Not a party to this reservation");
        }
    }

    private void audit(Long actorId, String action, Long reservationId, String details) {
        auditLogs.save(new AuditLog(users.getReferenceById(actorId), action, "DonationReservation", reservationId, details));
    }

    private ReservationView toView(DonationReservation r, Role viewerRole) {
        FoodDonation d = r.getDonation();
        boolean owner = viewerRole != Role.RECIPIENT;
        boolean addressVisible = owner
                || r.getStatus() == ReservationStatus.ACTIVE || r.getStatus() == ReservationStatus.FULFILLED;
        Organization donorOrganization = d.getDonorOrganization();
        Organization recipient = r.getRecipientOrganization();
        return new ReservationView(r.getId(), d.getId(), d.getTitle(), r.getStatus(), recipient.getName(),
                r.getReservedBy().getDisplayName(), local(r.getReservedAt()), local(r.getClosedAt()),
                r.getClosedBy() == null ? null : r.getClosedBy().getDisplayName(), r.getCloseReason(),
                d.getFoodCategory(), d.getQuantity(), d.getUnit(), d.getStorageRequirement(), d.getHandlingNotes(),
                d.getAllergenInfo(), local(d.getPickupDeadline()),
                donorOrganization != null ? donorOrganization.getName() : "Individual donor",
                addressVisible && donorOrganization != null ? donorOrganization.getContactPhone() : null,
                owner ? recipient.getContactPhone() : null,
                addressVisible, addressVisible ? d.getPickupAddressLine() : null,
                d.getPickupCity(),
                addressVisible ? d.getPickupPostalCode() : null,
                r.getStatus() == ReservationStatus.ACTIVE && d.getStatus() == DonationStatus.RESERVED);
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }
}
