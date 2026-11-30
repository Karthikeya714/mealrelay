package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.AdminViews.AuditRow;
import com.mealrelay.dto.AdminViews.ComplaintDetail;
import com.mealrelay.dto.AdminViews.ComplaintRow;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Complaint;
import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.ComplaintStatus;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.InvalidComplaintException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.ComplaintRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
 * Complaints: filed by someone who took part in a donation, reviewed by an administrator.
 *
 * <pre>
 * OPEN -> IN_REVIEW, RESOLVED, DISMISSED      IN_REVIEW -> RESOLVED, DISMISSED      (RESOLVED, DISMISSED are final)
 * </pre>
 *
 * <p>Who may file: the donor who owns the donation, a user of an organization that reserved it, or a volunteer who
 * took a pickup of it. Nobody else (so a complaint cannot be used to snoop on, or to harass, strangers). Filing is
 * idempotent: the same person, donation and category cannot have two open complaints, and one person may have at most
 * ten open at a time. A final decision needs a note. Every filing and every decision is audited and the reporter is told.
 */
@Service
public class ComplaintService {

    private static final Logger log = LoggerFactory.getLogger(ComplaintService.class);
    private static final int MAX_TEXT = 1000;
    private static final int MAX_OPEN_PER_PERSON = 10;
    private static final EnumSet<ComplaintStatus> OPEN = EnumSet.of(ComplaintStatus.OPEN, ComplaintStatus.IN_REVIEW);

    private final ComplaintRepository complaints;
    private final FoodDonationRepository donations;
    private final DonationReservationRepository reservations;
    private final PickupAssignmentRepository assignments;
    private final UserRepository users;
    private final AuditLogRepository auditLogs;
    private final NotificationService notificationService;
    private final Clock clock;
    private final ZoneId zone;

    public ComplaintService(ComplaintRepository complaints, FoodDonationRepository donations,
                            DonationReservationRepository reservations, PickupAssignmentRepository assignments,
                            UserRepository users, AuditLogRepository auditLogs, NotificationService notificationService,
                            Clock clock, AppProperties properties) {
        this.complaints = complaints;
        this.donations = donations;
        this.reservations = reservations;
        this.assignments = assignments;
        this.users = users;
        this.auditLogs = auditLogs;
        this.notificationService = notificationService;
        this.clock = clock;
        this.zone = properties.timeZone();
    }

    // ---------- the person who files ----------

    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional
    public ComplaintRow file(Long userId, Long donationId, ComplaintCategory category, String description) {
        User reporter = users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
        FoodDonation donation = donations.findById(donationId)
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        if (!isParty(reporter, donation)) {
            // looks the same as a missing donation, so nobody can probe which donations exist
            throw new ResourceNotFoundException("Donation not found");
        }
        if (category == null) {
            throw new InvalidComplaintException("Please choose what the problem is about.");
        }
        String text = description == null ? "" : description.trim();
        if (text.isEmpty()) {
            throw new InvalidComplaintException("Please describe the problem.");
        }
        if (text.length() > MAX_TEXT) {
            throw new InvalidComplaintException("The description can have at most " + MAX_TEXT + " characters.");
        }
        // a double click files nothing new: the open complaint is returned
        if (complaints.existsByReporterIdAndDonationIdAndCategoryAndStatusIn(userId, donationId, category, OPEN)) {
            return complaints.findByReporterId(userId, PageRequest.of(0, 100, Sort.by(Sort.Order.desc("id")))).stream()
                    .filter(c -> c.getDonation().getId().equals(donationId) && c.getCategory() == category && OPEN.contains(c.getStatus()))
                    .findFirst().map(c -> toRow(c, true)).orElseThrow();
        }
        if (complaints.countByReporterIdAndStatusIn(userId, OPEN) >= MAX_OPEN_PER_PERSON) {
            throw new InvalidComplaintException("You already have " + MAX_OPEN_PER_PERSON
                    + " open complaints. Please wait until some are reviewed.");
        }
        Complaint complaint = complaints.saveAndFlush(new Complaint(reporter, donation, category, text));
        auditLogs.save(new AuditLog(reporter, "COMPLAINT_FILED", "Complaint", complaint.getId(),
                "donation=" + donationId + ", category=" + category));
        notificationService.complaintFiled(complaint.getId(), donation.getTitle(), category, userId);
        log.info("User id={} filed complaint id={} about donation id={}", userId, complaint.getId(), donationId);
        return toRow(complaint, false);
    }

    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional(readOnly = true)
    public Page<ComplaintRow> mine(Long userId, int page, int size) {
        requireActive(userId);
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return complaints.findByReporterId(userId, request).map(c -> toRow(c, false));
    }

    /** The donations a person may complain about: those they took part in, newest first (for the form). */
    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional(readOnly = true)
    public boolean mayComplainAbout(Long userId, Long donationId) {
        User user = requireActive(userId);
        return donations.findById(donationId).map(d -> isParty(user, d)).orElse(false);
    }

    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional(readOnly = true)
    public String donationTitleFor(Long userId, Long donationId) {
        User user = requireActive(userId);
        FoodDonation donation = donations.findById(donationId).filter(d -> isParty(user, d))
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        return donation.getTitle();
    }

    // ---------- the administrator ----------

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<ComplaintRow> list(Long adminId, Set<ComplaintStatus> statuses, int page, int size) {
        requireAdmin(adminId);
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
        Set<ComplaintStatus> wanted = statuses == null || statuses.isEmpty() ? EnumSet.allOf(ComplaintStatus.class) : statuses;
        return complaints.findByStatusIn(wanted, request).map(c -> toRow(c, true));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public ComplaintDetail detail(Long adminId, Long complaintId) {
        requireAdmin(adminId);
        Complaint complaint = complaints.findById(complaintId)
                .orElseThrow(() -> new ResourceNotFoundException("Complaint not found"));
        FoodDonation donation = complaint.getDonation();
        List<DonationReservation> held = reservations.findByDonationIdOrderByReservedAtAsc(donation.getId());
        Set<String> organizations = new LinkedHashSet<>();
        held.forEach(r -> organizations.add(r.getRecipientOrganization().getName()));
        Set<String> volunteers = new LinkedHashSet<>();
        for (PickupAssignment a : assignments.findByReservationDonationIdOrderByAssignedAtAsc(donation.getId())) {
            if (a.getVolunteer() != null) {
                volunteers.add(a.getVolunteer().getDisplayName());
            }
        }
        List<AuditRow> history = auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("Complaint", complaintId).stream()
                .map(a -> new AuditRow(a.getId(), LocalDateTime.ofInstant(a.getOccurredAt(), zone),
                        a.getActor() == null ? "system" : a.getActor().getEmail(),
                        a.getActor() == null ? null : a.getActor().getRole(), a.getAction(), a.getEntityType(),
                        a.getEntityId(), a.getDetails())).toList();
        User donor = donation.getDonor();
        return new ComplaintDetail(toRow(complaint, true), donation.getStatus(),
                donor.getDisplayName() + " (" + donor.getEmail() + ")", List.copyOf(organizations), List.copyOf(volunteers), history);
    }

    /**
     * Moves a complaint forward. A final decision (resolved or dismissed) needs a note, which the reporter sees. Two
     * administrators acting at once run one after the other, and the second sees the first one's result.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ComplaintRow review(Long adminId, Long complaintId, ComplaintStatus newStatus, String note) {
        User admin = requireAdmin(adminId);
        Complaint complaint = complaints.lockById(complaintId)
                .orElseThrow(() -> new ResourceNotFoundException("Complaint not found"));
        ComplaintStatus before = complaint.getStatus();
        if (newStatus == null || before.isFinal() || newStatus == ComplaintStatus.OPEN || newStatus == before) {
            throw new InvalidComplaintException(before.isFinal()
                    ? "This complaint is already " + before.getLabel().toLowerCase() + "."
                    : "A complaint cannot move from " + before.getLabel().toLowerCase() + " to "
                            + (newStatus == null ? "nothing" : newStatus.getLabel().toLowerCase()) + ".");
        }
        String cleanNote = note == null ? "" : note.trim();
        if (cleanNote.length() > MAX_TEXT) {
            throw new InvalidComplaintException("The note can have at most " + MAX_TEXT + " characters.");
        }
        if (newStatus.isFinal() && cleanNote.isEmpty()) {
            throw new InvalidComplaintException("Please write a note for the person who filed it.");
        }
        complaint.review(newStatus, admin, clock.instant(), cleanNote.isEmpty() ? null : cleanNote);
        complaints.saveAndFlush(complaint);
        auditLogs.save(new AuditLog(admin, "COMPLAINT_REVIEWED", "Complaint", complaintId, before + " -> " + newStatus));
        notificationService.complaintUpdated(complaintId, complaint.getReporter().getId(), newStatus,
                complaint.getDonation().getTitle(), cleanNote.isEmpty() ? null : cleanNote);
        log.info("Admin id={} moved complaint id={} from {} to {}", adminId, complaintId, before, newStatus);
        return toRow(complaint, true);
    }

    // ---------- helpers ----------

    /** A party to the donation: its donor, a user of an organization that reserved it, or a volunteer who took a pickup. */
    private boolean isParty(User user, FoodDonation donation) {
        return switch (user.getRole()) {
            case DONOR -> donation.getDonor().getId().equals(user.getId());
            case RECIPIENT -> user.getOrganization() != null
                    && reservations.findByDonationIdOrderByReservedAtAsc(donation.getId()).stream()
                    .anyMatch(r -> r.getRecipientOrganization().getId().equals(user.getOrganization().getId()));
            case VOLUNTEER -> assignments.findByReservationDonationIdOrderByAssignedAtAsc(donation.getId()).stream()
                    .anyMatch(a -> a.getVolunteer() != null && a.getVolunteer().getId().equals(user.getId()));
            case ADMIN -> false;
        };
    }

    /** The reporter's name is shown only to administrators. */
    private ComplaintRow toRow(Complaint c, boolean forAdmin) {
        User reporter = c.getReporter();
        return new ComplaintRow(c.getId(), c.getDonation().getId(), c.getDonation().getTitle(), c.getCategory(),
                c.getDescription(), c.getStatus(), local(c.getCreatedAt()),
                forAdmin ? reporter.getDisplayName() + " (" + reporter.getEmail() + ")" : null, forAdmin ? reporter.getRole() : null,
                c.getReviewedBy() == null ? null : c.getReviewedBy().getDisplayName(), local(c.getReviewedAt()),
                c.getResolutionNote());
    }

    private User requireActive(Long userId) {
        return users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
    }

    private User requireAdmin(Long adminId) {
        return users.findById(adminId).filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may review complaints"));
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }
}
