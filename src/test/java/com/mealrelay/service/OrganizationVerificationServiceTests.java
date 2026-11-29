package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.PendingOrganizationView;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.exception.ResourceNotFoundException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.test.context.support.WithMockUser;

class OrganizationVerificationServiceTests extends IntegrationTestBase {

    @Autowired
    private OrganizationVerificationService service;

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminVerifiesPendingOrganizationAndTheDecisionIsAudited() {
        User admin = saveUser(Role.ADMIN);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        service.verify(org.getId(), admin.getId());

        Organization reloaded = organizations.findById(org.getId()).orElseThrow();
        assertThat(reloaded.getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(reloaded.getVerifiedBy().getId()).isEqualTo(admin.getId());
        assertThat(reloaded.getVerifiedAt()).isNotNull();
        List<AuditLog> trail = auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("Organization", org.getId());
        assertThat(trail).hasSize(1);
        assertThat(trail.get(0).getAction()).isEqualTo("ORGANIZATION_VERIFIED");
        assertThat(trail.get(0).getActor().getId()).isEqualTo(admin.getId());
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void adminRejectsPendingOrganization() {
        User admin = saveUser(Role.ADMIN);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        service.reject(org.getId(), admin.getId());

        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.REJECTED);
        assertThat(auditLogs.findByEntityTypeAndEntityIdOrderByOccurredAtAsc("Organization", org.getId()))
                .extracting(AuditLog::getAction).containsExactly("ORGANIZATION_REJECTED");
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void anAlreadyDecidedOrganizationCannotBeDecidedAgain() {
        User admin = saveUser(Role.ADMIN);
        for (VerificationStatus decided : List.of(VerificationStatus.VERIFIED, VerificationStatus.REJECTED,
                VerificationStatus.SUSPENDED)) {
            Organization org = saveRecipientOrganization(decided);

            assertThatThrownBy(() -> service.verify(org.getId(), admin.getId()))
                    .isInstanceOf(InvalidOrganizationStateException.class);
            assertThatThrownBy(() -> service.reject(org.getId(), admin.getId()))
                    .isInstanceOf(InvalidOrganizationStateException.class);
            assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus()).isEqualTo(decided);
        }
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void donorOrganizationsAreNotVerifiedThroughThisProcess() {
        User admin = saveUser(Role.ADMIN);
        Organization donorOrg = organizations.saveAndFlush(
                new Organization("Bakery", OrganizationType.DONOR, "1 Street", "Pune"));

        assertThatThrownBy(() -> service.verify(donorOrg.getId(), admin.getId()))
                .isInstanceOf(InvalidOrganizationStateException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void unknownOrganizationIsNotFound() {
        User admin = saveUser(Role.ADMIN);

        assertThatThrownBy(() -> service.verify(999_999_999L, admin.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @WithMockUser(roles = "DONOR")
    void nonAdminSessionsAreDeniedByTheService() {
        User admin = saveUser(Role.ADMIN);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        assertThatThrownBy(() -> service.verify(org.getId(), admin.getId())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.reject(org.getId(), admin.getId())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.listPendingRecipientOrganizations()).isInstanceOf(AccessDeniedException.class);
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    void callsWithoutAnyAuthenticationAreDenied() {
        User admin = saveUser(Role.ADMIN);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        assertThatThrownBy(() -> service.verify(org.getId(), admin.getId()))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void actingUserIsCheckedInTheDatabaseNotJustInTheSession() {
        User notAnAdmin = saveUser(Role.DONOR);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);
        Organization org = saveRecipientOrganization(VerificationStatus.PENDING);

        assertThatThrownBy(() -> service.verify(org.getId(), notAnAdmin.getId()))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.verify(org.getId(), disabledAdmin.getId()))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(organizations.findById(org.getId()).orElseThrow().getVerificationStatus())
                .isEqualTo(VerificationStatus.PENDING);
    }

    @Test
    @WithMockUser(roles = "ADMIN")
    void pendingQueueListsOnlyPendingRecipientOrganizationsWithContact() {
        User recipient = saveRecipient(VerificationStatus.PENDING);
        saveRecipient(VerificationStatus.VERIFIED);
        saveRecipient(VerificationStatus.REJECTED);
        organizations.saveAndFlush(new Organization("Bakery", OrganizationType.DONOR, "1 Street", "Pune"));

        List<PendingOrganizationView> queue = service.listPendingRecipientOrganizations();

        PendingOrganizationView mine = queue.stream()
                .filter(v -> v.id().equals(recipient.getOrganization().getId())).findFirst().orElseThrow();
        assertThat(mine.contactEmail()).isEqualTo(recipient.getEmail());
        assertThat(mine.contactName()).isEqualTo(recipient.getDisplayName());
        assertThat(queue).allSatisfy(v -> assertThat(organizations.findById(v.id()).orElseThrow()
                .getVerificationStatus()).isEqualTo(VerificationStatus.PENDING));
    }
}
