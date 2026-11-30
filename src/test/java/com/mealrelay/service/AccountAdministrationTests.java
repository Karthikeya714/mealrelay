package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.AdminViews.AccountRow;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.InvalidAccountActionException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.security.MealRelayUserDetailsService;
import com.mealrelay.service.AccountAdminService.State;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;

/** Suspending and reactivating accounts: who may, what it stops, what it releases, and the audit trail. */
class AccountAdministrationTests extends NotificationTestBase {

    @Autowired
    private AccountAdminService service;
    @Autowired
    private DonationService donationService;
    @Autowired
    private MealRelayUserDetailsService userDetailsService;

    private User admin;

    @BeforeEach
    void admin() {
        admin = saveUser(Role.ADMIN);
    }

    private void suspend(User target, String reason) {
        TestRoles.run("ADMIN", () -> service.suspend(admin.getId(), target.getId(), reason));
    }

    private User reloaded(User u) {
        entityManager.flush();
        entityManager.clear();
        return users.findById(u.getId()).orElseThrow();
    }

    private List<AuditLog> audits(String action, User target) {
        auditLogs.flush();
        return auditLogs.findAll().stream().filter(a -> a.getAction().equals(action) && a.getEntityId().equals(target.getId())).toList();
    }

    // ---------- suspend ----------

    @Test
    void suspendingRecordsWhoWhenAndWhyAndStopsSignIn() {
        User target = saveUser(Role.DONOR);

        suspend(target, "Repeated false listings");

        User suspended = reloaded(target);
        assertThat(suspended.isEnabled()).isFalse();
        assertThat(suspended.getSuspensionReason()).isEqualTo("Repeated false listings");
        assertThat(suspended.getSuspendedAt()).isNotNull();
        assertThat(suspended.getSuspendedBy().getId()).isEqualTo(admin.getId());
        assertThat(userDetailsService.loadUserByUsername(target.getEmail()).isEnabled()).as("the sign-in is refused").isFalse();
        assertThat(audits("USER_SUSPENDED", target)).hasSize(1);
        assertThat(audits("USER_SUSPENDED", target).get(0).getActor().getId()).isEqualTo(admin.getId());
        assertThat(audits("USER_SUSPENDED", target).get(0).getDetails()).doesNotContain("Repeated false listings");
    }

    @Test
    void aSessionThatIsAlreadyOpenCannotDoAnythingAfterTheSuspension() {
        User donor = saveUser(Role.DONOR);
        suspend(donor, "Pause");

        assertThatThrownBy(() -> TestRoles.run("DONOR", () -> donationService.create(donor.getId(), validDonationForm())))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aReasonIsRequiredAndLimited() {
        User target = saveUser(Role.DONOR);

        assertThatThrownBy(() -> suspend(target, " ")).isInstanceOf(InvalidAccountActionException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> suspend(target, "x".repeat(501))).isInstanceOf(InvalidAccountActionException.class);
        assertThat(reloaded(target).isEnabled()).isTrue();
    }

    @Test
    void administratorsAndTheActorCannotBeSuspended() {
        User otherAdmin = saveUser(Role.ADMIN);

        assertThatThrownBy(() -> suspend(otherAdmin, "No")).isInstanceOf(InvalidAccountActionException.class)
                .hasMessageContaining("Administrator");
        assertThatThrownBy(() -> suspend(admin, "Myself")).isInstanceOf(InvalidAccountActionException.class);
        assertThat(reloaded(otherAdmin).isEnabled()).isTrue();
        assertThat(reloaded(admin).isEnabled()).isTrue();
    }

    @Test
    void anAlreadySuspendedOrUnknownAccountIsRefused() {
        User target = saveUser(Role.DONOR);
        suspend(target, "First");

        assertThatThrownBy(() -> suspend(target, "Second")).isInstanceOf(InvalidAccountActionException.class)
                .hasMessageContaining("already suspended");
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.suspend(admin.getId(), 999_999_999L, "x")))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(audits("USER_SUSPENDED", target)).hasSize(1);
    }

    @Test
    void aVolunteersWaitingPickupsGoBackOnTheBoardWhenTheyAreSuspended() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);

        suspend(volunteer, "Unreliable");

        entityManager.flush();
        entityManager.clear();
        assertThat(assignmentRepository.findById(id).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(assignmentRepository.findById(id).orElseThrow().getClosedBy().getId()).isEqualTo(admin.getId());
        assertThat(notificationsOf(donor, NotificationType.PICKUP_CANCELLED)).as("the volunteer did not withdraw: no such message").isEmpty();
        assertThat(notificationsOf(volunteer, NotificationType.PICKUP_CANCELLED)).hasSize(1);
        assertThat(audits("USER_SUSPENDED", volunteer).get(0).getDetails()).contains("released 1 pickup(s)");
        // the pickup can be taken by someone else
        User other = volunteer();
        assertThat(accept(other, r)).isNotEqualTo(id);
    }

    @Test
    void aVolunteerCarryingFoodCannotBeSuspendedAndNothingChanges() {
        Reserved onTheRoad = reserved();
        Reserved waiting = reserved();
        User volunteer = volunteer();
        Long carrying = accept(volunteer, onTheRoad);
        Long waitingId = accept(volunteer, waiting);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), carrying));

        assertThatThrownBy(() -> suspend(volunteer, "Pause")).isInstanceOf(InvalidAccountActionException.class)
                .hasMessageContaining("carrying food");

        assertThat(reloaded(volunteer).isEnabled()).isTrue();
        assertThat(assignmentRepository.findById(waitingId).orElseThrow().getStatus()).as("nothing was released")
                .isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(donationStatus(onTheRoad.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    // ---------- reactivate ----------

    @Test
    void reactivatingRestoresTheAccountClearsTheRecordAndIsAudited() {
        User target = saveUser(Role.DONOR);
        suspend(target, "Pause");

        TestRoles.run("ADMIN", () -> service.reactivate(admin.getId(), target.getId()));

        User back = reloaded(target);
        assertThat(back.isEnabled()).isTrue();
        assertThat(back.getSuspendedAt()).isNull();
        assertThat(back.getSuspensionReason()).isNull();
        assertThat(back.getSuspendedBy()).isNull();
        assertThat(userDetailsService.loadUserByUsername(target.getEmail()).isEnabled()).isTrue();
        assertThat(audits("USER_REACTIVATED", target)).hasSize(1);
        assertThat(TestRoles.as("DONOR", () -> donationService.create(target.getId(), validDonationForm())).id()).isNotNull();
    }

    @Test
    void anAccountThatIsNotSuspendedCannotBeReactivated() {
        User target = saveUser(Role.DONOR);

        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.reactivate(admin.getId(), target.getId())))
                .isInstanceOf(InvalidAccountActionException.class).hasMessageContaining("not suspended");
        assertThat(audits("USER_REACTIVATED", target)).isEmpty();
    }

    // ---------- the list ----------

    @Test
    void theListFiltersByRoleStateAndSearchWithPaging() {
        User donorA = saveUser(Role.DONOR);
        User donorB = saveUser(Role.DONOR);
        User volunteer = saveUser(Role.VOLUNTEER);
        suspend(donorB, "Pause");
        entityManager.flush();

        Page<AccountRow> donors = TestRoles.as("ADMIN", () -> service.list(Role.DONOR, State.ALL, "", 0, 100));
        Page<AccountRow> suspended = TestRoles.as("ADMIN", () -> service.list(null, State.SUSPENDED, "", 0, 100));
        Page<AccountRow> active = TestRoles.as("ADMIN", () -> service.list(Role.DONOR, State.ACTIVE, "", 0, 100));
        Page<AccountRow> byEmail = TestRoles.as("ADMIN", () -> service.list(null, State.ALL, donorA.getEmail().toUpperCase(), 0, 10));
        Page<AccountRow> paged = TestRoles.as("ADMIN", () -> service.list(null, State.ALL, "", 0, 2));

        assertThat(donors.getContent()).extracting(AccountRow::id).contains(donorA.getId(), donorB.getId()).doesNotContain(volunteer.getId());
        assertThat(suspended.getContent()).extracting(AccountRow::id).contains(donorB.getId()).doesNotContain(donorA.getId());
        assertThat(active.getContent()).extracting(AccountRow::id).contains(donorA.getId()).doesNotContain(donorB.getId());
        assertThat(byEmail.getContent()).extracting(AccountRow::id).containsExactly(donorA.getId());
        assertThat(paged.getContent()).hasSize(2);
        assertThat(paged.getTotalElements()).isGreaterThan(2);
        AccountRow row = suspended.getContent().stream().filter(r -> r.id().equals(donorB.getId())).findFirst().orElseThrow();
        assertThat(row.suspensionReason()).isEqualTo("Pause");
        assertThat(row.suspendedByName()).isEqualTo(admin.getDisplayName());
        assertThat(row.enabled()).isFalse();
    }

    @Test
    void percentSignsAndUnderscoresInASearchAreLiteral() {
        saveUser(Role.DONOR);

        Page<AccountRow> percent = TestRoles.as("ADMIN", () -> service.list(null, State.ALL, "%", 0, 10));
        Page<AccountRow> underscore = TestRoles.as("ADMIN", () -> service.list(null, State.ALL, "_", 0, 10));

        assertThat(percent.getTotalElements()).isZero();
        assertThat(underscore.getTotalElements()).isZero();
    }

    // ---------- who may do it ----------

    @Test
    void onlyActiveAdministratorsMayManageAccounts() {
        User target = saveUser(Role.DONOR);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);

        for (String role : new String[]{"DONOR", "RECIPIENT", "VOLUNTEER"}) {
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.suspend(admin.getId(), target.getId(), "x"))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.list(null, State.ALL, "", 0, 10))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
        }
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.suspend(target.getId(), target.getId(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.suspend(disabledAdmin.getId(), target.getId(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(reloaded(target).isEnabled()).isTrue();
    }
}
