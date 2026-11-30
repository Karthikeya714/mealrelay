package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.AdminViews.OrganizationRow;
import com.mealrelay.dto.PendingOrganizationView;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrator-controlled status of recipient organizations: verify, reject, suspend and reinstate.
 *
 * <pre>
 * PENDING   -> VERIFIED, REJECTED (a reason is required)
 * VERIFIED  -> SUSPENDED (a reason is required)
 * SUSPENDED -> VERIFIED (reinstated)
 * REJECTED  -> (final; the organization registers again)
 * </pre>
 *
 * <p>Every method is limited to ADMIN twice: by {@code @PreAuthorize} on the session, and by re-reading the acting
 * user from the database. Each decision is audited and the organization's users are notified. Two admins deciding at
 * once is caught by the row lock and the optimistic-lock version on the organization.
 *
 * <p><b>Suspending</b> is refused while food is on the road to the organization (resolve those deliveries first); it
 * releases the organization's other active reservations so the food goes back to everyone else.
 */
@Service
public class OrganizationVerificationService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationVerificationService.class);
    private static final int MAX_REASON = 500;

    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final AuditLogRepository auditLogs;
    private final DonationReservationRepository reservations;
    private final ReservationService reservationService;
    private final NotificationService notificationService;
    private final Clock clock;
    private final ZoneId zone;

    public OrganizationVerificationService(OrganizationRepository organizations, UserRepository users,
                                           AuditLogRepository auditLogs, DonationReservationRepository reservations,
                                           ReservationService reservationService, NotificationService notificationService,
                                           Clock clock, AppProperties properties) {
        this.organizations = organizations;
        this.users = users;
        this.auditLogs = auditLogs;
        this.reservations = reservations;
        this.reservationService = reservationService;
        this.notificationService = notificationService;
        this.clock = clock;
        this.zone = properties.timeZone();
    }

    // ---------- lists ----------

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<PendingOrganizationView> listPendingRecipientOrganizations() {
        List<Organization> pending = organizations.findByOrganizationTypeAndVerificationStatus(
                OrganizationType.RECIPIENT, VerificationStatus.PENDING);
        Map<Long, User> contactByOrganization = users
                .findByOrganizationIdIn(pending.stream().map(Organization::getId).toList()).stream()
                .collect(Collectors.toMap(u -> u.getOrganization().getId(), Function.identity(),
                        (first, second) -> first));
        return pending.stream()
                .sorted(Comparator.comparing(Organization::getCreatedAt))
                .map(o -> {
                    User contact = contactByOrganization.get(o.getId());
                    return new PendingOrganizationView(o.getId(), o.getName(), o.getAddressLine(), o.getCity(),
                            o.getCreatedAt(), contact == null ? null : contact.getDisplayName(),
                            contact == null ? null : contact.getEmail());
                })
                .toList();
    }

    /**
     * Recipient organizations in one status (or all of them if {@code status} is null), newest first, one page at a
     * time, with the figures an administrator needs to decide.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<OrganizationRow> list(VerificationStatus status, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        Page<Organization> found = status == null
                ? organizations.findByOrganizationType(OrganizationType.RECIPIENT, request)
                : organizations.findByOrganizationTypeAndVerificationStatus(OrganizationType.RECIPIENT, status, request);
        Map<Long, List<User>> usersByOrganization = users
                .findByOrganizationIdIn(found.getContent().stream().map(Organization::getId).toList()).stream()
                .collect(Collectors.groupingBy(u -> u.getOrganization().getId()));
        return found.map(o -> {
            List<User> members = usersByOrganization.getOrDefault(o.getId(), List.of());
            User contact = members.stream().min(Comparator.comparing(User::getId)).orElse(null);
            return new OrganizationRow(o.getId(), o.getName(), o.getVerificationStatus(), o.getStatusReason(),
                    o.getAddressLine(), o.getCity(), local(o.getCreatedAt()), local(o.getVerifiedAt()),
                    o.getVerifiedBy() == null ? null : o.getVerifiedBy().getDisplayName(),
                    contact == null ? null : contact.getDisplayName(), contact == null ? null : contact.getEmail(),
                    members.size(), reservations.countByRecipientOrganizationIdAndStatus(o.getId(), ReservationStatus.ACTIVE));
        });
    }

    // ---------- decisions ----------

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void verify(Long organizationId, Long adminUserId) {
        decide(organizationId, adminUserId, VerificationStatus.VERIFIED, "ORGANIZATION_VERIFIED", null);
    }

    /** Rejects without a reason. Kept for older callers; the administration page always asks for a reason. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void reject(Long organizationId, Long adminUserId) {
        decide(organizationId, adminUserId, VerificationStatus.REJECTED, "ORGANIZATION_REJECTED", null);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void reject(Long organizationId, Long adminUserId, String reason) {
        decide(organizationId, adminUserId, VerificationStatus.REJECTED, "ORGANIZATION_REJECTED", requireReason(reason));
    }

    /**
     * Suspends a verified organization. It can no longer find or reserve donations. Its active reservations are
     * released (so the food is available to others again); it is refused while the organization has food on the way.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void suspend(Long organizationId, Long adminUserId, String reason) {
        User admin = requireAdmin(adminUserId);
        String cleanReason = requireReason(reason);
        Organization organization = organizations.lockById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        requireRecipientOrganization(organization);
        if (organization.getVerificationStatus() != VerificationStatus.VERIFIED) {
            throw new InvalidOrganizationStateException("Only a verified organization can be suspended (it is "
                    + organization.getVerificationStatus() + ")");
        }
        long inTransit = reservations.countInTransit(organizationId, ReservationStatus.ACTIVE, DonationStatus.PICKED_UP);
        if (inTransit > 0) {
            throw new InvalidOrganizationStateException("This organization has " + inTransit + " delivery(ies) on the way. "
                    + "Let them finish, or mark them as failed, before suspending it.");
        }

        List<Long> toRelease = reservations.findByRecipientOrganizationIdAndStatus(organizationId, ReservationStatus.ACTIVE)
                .stream().map(DonationReservation::getId).toList();
        for (Long reservationId : toRelease) {
            try {
                // runs as the administrator, who may release any reservation; this also notifies the donors
                reservationService.cancel(adminUserId, reservationId, "The organization was suspended by an administrator");
            } catch (ReservationConflictException e) {
                throw new InvalidOrganizationStateException("A reservation could not be released: " + e.getMessage());
            }
        }

        // releasing cleared the persistence context, so read the organization again before changing it
        Organization fresh = organizations.findById(organizationId).orElseThrow();
        fresh.markVerification(VerificationStatus.SUSPENDED, users.getReferenceById(adminUserId), clock.instant(), cleanReason);
        organizations.saveAndFlush(fresh);
        auditLogs.save(new AuditLog(users.getReferenceById(adminUserId), "ORGANIZATION_SUSPENDED", "Organization", organizationId,
                "VERIFIED -> SUSPENDED, released " + toRelease.size() + " reservation(s)"));
        notificationService.organizationStatusChanged(organizationId, fresh.getName(), VerificationStatus.SUSPENDED, cleanReason);
        log.info("Admin id={} suspended organization id={}, released {} reservation(s)", admin.getId(), organizationId,
                toRelease.size());
    }

    /** Lets a suspended organization work again. */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void reinstate(Long organizationId, Long adminUserId) {
        User admin = requireAdmin(adminUserId);
        Organization organization = organizations.lockById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        requireRecipientOrganization(organization);
        if (organization.getVerificationStatus() != VerificationStatus.SUSPENDED) {
            throw new InvalidOrganizationStateException("Only a suspended organization can be reinstated (it is "
                    + organization.getVerificationStatus() + ")");
        }
        organization.markVerification(VerificationStatus.VERIFIED, admin, clock.instant(), null);
        organizations.saveAndFlush(organization);
        auditLogs.save(new AuditLog(admin, "ORGANIZATION_REINSTATED", "Organization", organizationId, "SUSPENDED -> VERIFIED"));
        notificationService.organizationStatusChanged(organizationId, organization.getName(), VerificationStatus.VERIFIED, null);
        log.info("Admin id={} reinstated organization id={}", admin.getId(), organizationId);
    }

    // ---------- helpers ----------

    private void decide(Long organizationId, Long adminUserId, VerificationStatus decision, String auditAction, String reason) {
        User admin = requireAdmin(adminUserId);
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        requireRecipientOrganization(organization);
        if (organization.getVerificationStatus() != VerificationStatus.PENDING) {
            throw new InvalidOrganizationStateException(
                    "Organization has already been decided (" + organization.getVerificationStatus() + ")");
        }
        // verified_at / verified_by record the admin's decision time and identity, for both outcomes.
        organization.markVerification(decision, admin, clock.instant(), reason);
        organizations.saveAndFlush(organization);
        auditLogs.save(new AuditLog(admin, auditAction, "Organization", organization.getId(),
                "PENDING -> " + decision));
        notificationService.organizationStatusChanged(organization.getId(), organization.getName(), decision, reason);
        log.info("Admin id={} set organization id={} to {}", admin.getId(), organization.getId(), decision);
    }

    private User requireAdmin(Long adminUserId) {
        return users.findById(adminUserId)
                .filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may decide"));
    }

    private static void requireRecipientOrganization(Organization organization) {
        if (organization.getOrganizationType() != OrganizationType.RECIPIENT) {
            throw new InvalidOrganizationStateException("Only recipient organizations are verified");
        }
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new InvalidOrganizationStateException("Please give a reason.");
        }
        if (trimmed.length() > MAX_REASON) {
            throw new InvalidOrganizationStateException("The reason can have at most " + MAX_REASON + " characters.");
        }
        return trimmed;
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }
}
