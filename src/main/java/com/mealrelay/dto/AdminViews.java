package com.mealrelay.dto;

import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.ComplaintStatus;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.VerificationStatus;
import java.time.LocalDateTime;
import java.util.List;

/** What the administration pages show. Contact details and reasons are for administrators (and the people concerned) only. */
public final class AdminViews {

    private AdminViews() {
    }

    /** One recipient organization in the administrator's list. */
    public record OrganizationRow(Long id, String name, VerificationStatus status, String statusReason, String addressLine,
                                  String city, LocalDateTime registeredAt, LocalDateTime decidedAt, String decidedByName,
                                  String contactName, String contactEmail, long users, long activeReservations) {
    }

    /** One account in the administrator's list. */
    public record AccountRow(Long id, String email, String displayName, Role role, String organizationName, boolean enabled,
                             LocalDateTime suspendedAt, String suspensionReason, String suspendedByName,
                             LocalDateTime createdAt) {
    }

    /** One audit entry. {@code actor} is the person's email, or "system" for scheduled work. */
    public record AuditRow(Long id, LocalDateTime occurredAt, String actor, Role actorRole, String action, String entityType,
                           Long entityId, String details) {
    }

    /** A complaint as its reporter or an administrator sees it. */
    public record ComplaintRow(Long id, Long donationId, String donationTitle, ComplaintCategory category, String description,
                               ComplaintStatus status, LocalDateTime createdAt, String reporterName, Role reporterRole,
                               String reviewedByName, LocalDateTime reviewedAt, String resolutionNote) {
    }

    /** What an administrator needs to review a complaint: the complaint and who took part in the donation. */
    public record ComplaintDetail(ComplaintRow complaint, DonationStatus donationStatus, String donorName,
                                  List<String> recipientOrganizations, List<String> volunteers, List<AuditRow> history) {
    }
}
