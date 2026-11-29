package com.mealrelay.service;

import com.mealrelay.dto.PendingOrganizationView;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrator-controlled verification of recipient organizations.
 *
 * <p>Every method is limited to ADMIN twice: by {@code @PreAuthorize} on the session, and by
 * re-reading the acting user from the database. Only PENDING recipient organizations can be decided
 * here. Two admins deciding at once is caught by the optimistic-lock version on the organization.
 */
@Service
public class OrganizationVerificationService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationVerificationService.class);

    private final OrganizationRepository organizations;
    private final UserRepository users;
    private final AuditLogRepository auditLogs;
    private final Clock clock;

    public OrganizationVerificationService(OrganizationRepository organizations, UserRepository users,
                                           AuditLogRepository auditLogs, Clock clock) {
        this.organizations = organizations;
        this.users = users;
        this.auditLogs = auditLogs;
        this.clock = clock;
    }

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

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void verify(Long organizationId, Long adminUserId) {
        decide(organizationId, adminUserId, VerificationStatus.VERIFIED, "ORGANIZATION_VERIFIED");
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void reject(Long organizationId, Long adminUserId) {
        decide(organizationId, adminUserId, VerificationStatus.REJECTED, "ORGANIZATION_REJECTED");
    }

    private void decide(Long organizationId, Long adminUserId, VerificationStatus decision, String auditAction) {
        User admin = users.findById(adminUserId)
                .filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may decide"));
        Organization organization = organizations.findById(organizationId)
                .orElseThrow(() -> new ResourceNotFoundException("Organization not found"));
        if (organization.getOrganizationType() != OrganizationType.RECIPIENT) {
            throw new InvalidOrganizationStateException("Only recipient organizations are verified");
        }
        if (organization.getVerificationStatus() != VerificationStatus.PENDING) {
            throw new InvalidOrganizationStateException(
                    "Organization has already been decided (" + organization.getVerificationStatus() + ")");
        }
        // verified_at / verified_by record the admin's decision time and identity, for both outcomes.
        organization.markVerification(decision, admin, clock.instant());
        organizations.saveAndFlush(organization);
        auditLogs.save(new AuditLog(admin, auditAction, "Organization", organization.getId(),
                "PENDING -> " + decision));
        log.info("Admin id={} set organization id={} to {}", admin.getId(), organization.getId(), decision);
    }
}
