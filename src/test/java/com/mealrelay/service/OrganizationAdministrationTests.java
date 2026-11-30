package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.AdminViews.OrganizationRow;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidOrganizationStateException;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.ReservationConflictException;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;

/** Reject with a reason, suspend and reinstate organizations: rules, side effects, audit and who may do it. */
class OrganizationAdministrationTests extends NotificationTestBase {

    @Autowired
    private OrganizationVerificationService service;

    private User admin;

    @BeforeEach
    void admin() {
        admin = saveUser(Role.ADMIN);
    }

    private void asAdmin(Runnable action) {
        TestRoles.run("ADMIN", action);
    }

    private Organization reload(Organization o) {
        entityManager.flush();
        entityManager.clear();
        return organizations.findById(o.getId()).orElseThrow();
    }

    private List<AuditLog> auditsFor(Organization o, String action) {
        auditLogs.flush();
        return auditLogs.findAll().stream().filter(a -> a.getAction().equals(action) && a.getEntityId().equals(o.getId())).toList();
    }

    // ---------- reject ----------

    @Test
    void rejectingNeedsAReasonAndStoresIt() {
        User pending = saveRecipient(VerificationStatus.PENDING);
        Organization org = pending.getOrganization();

        assertThatThrownBy(() -> asAdmin(() -> service.reject(org.getId(), admin.getId(), "  ")))
                .isInstanceOf(InvalidOrganizationStateException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> asAdmin(() -> service.reject(org.getId(), admin.getId(), "x".repeat(501))))
                .isInstanceOf(InvalidOrganizationStateException.class);
        assertThat(reload(org).getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);

        asAdmin(() -> service.reject(org.getId(), admin.getId(), "Could not confirm this is a registered charity"));

        Organization rejected = reload(org);
        assertThat(rejected.getVerificationStatus()).isEqualTo(VerificationStatus.REJECTED);
        assertThat(rejected.getStatusReason()).isEqualTo("Could not confirm this is a registered charity");
        assertThat(rejected.getVerifiedBy().getId()).isEqualTo(admin.getId());
        assertThat(auditsFor(org, "ORGANIZATION_REJECTED")).hasSize(1);
        assertThat(auditsFor(org, "ORGANIZATION_REJECTED").get(0).getActor().getId()).isEqualTo(admin.getId());
    }

    @Test
    void theOrganizationIsToldWhyItWasRejectedAndWhenItIsVerified() {
        User pending = saveRecipient(VerificationStatus.PENDING);
        User colleague = colleagueOf(pending);
        Organization org = pending.getOrganization();

        asAdmin(() -> service.reject(org.getId(), admin.getId(), "Address could not be confirmed"));

        for (User member : List.of(pending, colleague)) {
            List<Notification> told = notificationsOf(member, NotificationType.ORGANIZATION_STATUS_CHANGED);
            assertThat(told).hasSize(1);
            assertThat(told.get(0).getMessage()).contains("was not verified").contains("Address could not be confirmed");
            assertThat(told.get(0).getLinkPath()).isEqualTo("/recipient/home");
        }

        User other = saveRecipient(VerificationStatus.PENDING);
        asAdmin(() -> service.verify(other.getOrganization().getId(), admin.getId()));
        assertThat(notificationsOf(other, NotificationType.ORGANIZATION_STATUS_CHANGED).get(0).getMessage()).contains("is verified");
    }

    @Test
    void theOlderRejectWithoutAReasonStillWorks() {
        User pending = saveRecipient(VerificationStatus.PENDING);

        asAdmin(() -> service.reject(pending.getOrganization().getId(), admin.getId()));

        assertThat(reload(pending.getOrganization()).getVerificationStatus()).isEqualTo(VerificationStatus.REJECTED);
    }

    @Test
    void aRejectedOrganizationStaysRejected() {
        User pending = saveRecipient(VerificationStatus.PENDING);
        Organization org = pending.getOrganization();
        asAdmin(() -> service.reject(org.getId(), admin.getId(), "No"));

        assertThatThrownBy(() -> asAdmin(() -> service.verify(org.getId(), admin.getId())))
                .isInstanceOf(InvalidOrganizationStateException.class);
        assertThatThrownBy(() -> asAdmin(() -> service.suspend(org.getId(), admin.getId(), "x")))
                .isInstanceOf(InvalidOrganizationStateException.class);
        assertThatThrownBy(() -> asAdmin(() -> service.reinstate(org.getId(), admin.getId())))
                .isInstanceOf(InvalidOrganizationStateException.class);
    }

    // ---------- suspend ----------

    @Test
    void suspendingNeedsAReasonAndAVerifiedOrganization() {
        User verified = saveRecipient(VerificationStatus.VERIFIED);
        User pending = saveRecipient(VerificationStatus.PENDING);

        assertThatThrownBy(() -> asAdmin(() -> service.suspend(verified.getOrganization().getId(), admin.getId(), "")))
                .isInstanceOf(InvalidOrganizationStateException.class).hasMessageContaining("reason");
        assertThatThrownBy(() -> asAdmin(() -> service.suspend(pending.getOrganization().getId(), admin.getId(), "Because")))
                .isInstanceOf(InvalidOrganizationStateException.class).hasMessageContaining("verified organization");
        assertThat(reload(verified.getOrganization()).getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
    }

    @Test
    void aSuspendedOrganizationIsRecordedAuditedAndTold() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        Organization org = member.getOrganization();

        asAdmin(() -> service.suspend(org.getId(), admin.getId(), "Complaints about food safety"));

        Organization suspended = reload(org);
        assertThat(suspended.getVerificationStatus()).isEqualTo(VerificationStatus.SUSPENDED);
        assertThat(suspended.getStatusReason()).isEqualTo("Complaints about food safety");
        assertThat(suspended.getVerifiedBy().getId()).isEqualTo(admin.getId());
        assertThat(auditsFor(org, "ORGANIZATION_SUSPENDED")).hasSize(1);
        List<Notification> told = notificationsOf(member, NotificationType.ORGANIZATION_STATUS_CHANGED);
        assertThat(told).hasSize(1);
        assertThat(told.get(0).getMessage()).contains("was suspended").contains("Complaints about food safety");
    }

    @Test
    void aSuspendedOrganizationCanNoLongerReserve() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        User other = saveRecipient(VerificationStatus.VERIFIED);
        Reserved before = reservedBy(other);
        asAdmin(() -> service.suspend(member.getOrganization().getId(), admin.getId(), "Pause"));
        Reserved free = reserved();

        assertThatThrownBy(() -> TestRoles.run("RECIPIENT", () -> reservationService.reserve(member.getId(), free.donationId())))
                .isInstanceOf(OrganizationNotVerifiedException.class);
        assertThat(before.reservationId()).isNotNull();
    }

    @Test
    void suspendingReleasesTheOrganizationsReservationsAndTellsTheDonors() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        Reserved first = reservedBy(member);
        Reserved second = reservedBy(member);
        User volunteer = volunteer();
        accept(volunteer, second);

        asAdmin(() -> service.suspend(member.getOrganization().getId(), admin.getId(), "Pause while we look into it"));

        assertThat(reservationStatus(first.reservationId())).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservationStatus(second.reservationId())).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(donationStatus(first.donationId())).as("the food is available to others again").isEqualTo(DonationStatus.AVAILABLE);
        assertThat(donationStatus(second.donationId())).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(reservation(first.reservationId()).getClosedBy().getId()).isEqualTo(admin.getId());
        assertThat(notificationsOf(donor, NotificationType.RESERVATION_RELEASED)).hasSize(2);
        assertThat(notificationsOf(volunteer, NotificationType.PICKUP_CANCELLED)).hasSize(1);
        assertThat(auditsFor(member.getOrganization(), "ORGANIZATION_SUSPENDED").get(0).getDetails()).contains("released 2 reservation(s)");
    }

    @Test
    void suspendingIsRefusedWhileFoodIsOnTheRoadAndChangesNothing() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        Reserved onTheRoad = reservedBy(member);
        Reserved waiting = reservedBy(member);
        User volunteer = volunteer();
        Long id = accept(volunteer, onTheRoad);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));

        assertThatThrownBy(() -> asAdmin(() -> service.suspend(member.getOrganization().getId(), admin.getId(), "Pause")))
                .isInstanceOf(InvalidOrganizationStateException.class).hasMessageContaining("on the way");

        assertThat(reload(member.getOrganization()).getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(reservationStatus(waiting.reservationId())).as("nothing was released").isEqualTo(ReservationStatus.ACTIVE);
        assertThat(donationStatus(onTheRoad.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void suspendingTwiceIsRefusedTheSecondTime() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        asAdmin(() -> service.suspend(member.getOrganization().getId(), admin.getId(), "First"));

        assertThatThrownBy(() -> asAdmin(() -> service.suspend(member.getOrganization().getId(), admin.getId(), "Second")))
                .isInstanceOf(InvalidOrganizationStateException.class);
        assertThat(auditsFor(member.getOrganization(), "ORGANIZATION_SUSPENDED")).hasSize(1);
    }

    @Test
    void donorOrganizationsAreNotPartOfThisWorkflow() {
        Organization donorOrg = organizations.saveAndFlush(new Organization("Kitchen", OrganizationType.DONOR, "1 St", "Pune"));

        assertThatThrownBy(() -> asAdmin(() -> service.suspend(donorOrg.getId(), admin.getId(), "x")))
                .isInstanceOf(InvalidOrganizationStateException.class).hasMessageContaining("recipient");
        assertThatThrownBy(() -> asAdmin(() -> service.suspend(999_999_999L, admin.getId(), "x")))
                .isInstanceOf(com.mealrelay.exception.ResourceNotFoundException.class);
    }

    // ---------- reinstate ----------

    @Test
    void reinstatingRestoresVerificationAndClearsTheReason() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        Organization org = member.getOrganization();
        asAdmin(() -> service.suspend(org.getId(), admin.getId(), "Pause"));

        asAdmin(() -> service.reinstate(org.getId(), admin.getId()));

        Organization back = reload(org);
        assertThat(back.getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(back.getStatusReason()).isNull();
        assertThat(auditsFor(org, "ORGANIZATION_REINSTATED")).hasSize(1);
        assertThat(notificationsOf(member, NotificationType.ORGANIZATION_STATUS_CHANGED)).hasSize(2);
        Long freeDonation = saveDonation(saveUser(Role.DONOR), DonationStatus.AVAILABLE).getId();
        assertThat(TestRoles.as("RECIPIENT", () -> reservationService.reserve(member.getId(), freeDonation)).id()).isNotNull();
    }

    @Test
    void onlyASuspendedOrganizationCanBeReinstated() {
        User verified = saveRecipient(VerificationStatus.VERIFIED);
        User pending = saveRecipient(VerificationStatus.PENDING);

        assertThatThrownBy(() -> asAdmin(() -> service.reinstate(verified.getOrganization().getId(), admin.getId())))
                .isInstanceOf(InvalidOrganizationStateException.class);
        assertThatThrownBy(() -> asAdmin(() -> service.reinstate(pending.getOrganization().getId(), admin.getId())))
                .isInstanceOf(InvalidOrganizationStateException.class);
    }

    // ---------- the list ----------

    @Test
    void theListShowsEachStatusPagedWithFiguresAndTheReason() {
        User verified = saveRecipient(VerificationStatus.VERIFIED);
        colleagueOf(verified);
        reservedBy(verified);
        User toSuspend = saveRecipient(VerificationStatus.VERIFIED);
        asAdmin(() -> service.suspend(toSuspend.getOrganization().getId(), admin.getId(), "Pause"));
        entityManager.flush();

        Page<OrganizationRow> suspended = TestRoles.as("ADMIN", () -> service.list(VerificationStatus.SUSPENDED, 0, 50));
        Page<OrganizationRow> verifiedPage = TestRoles.as("ADMIN", () -> service.list(VerificationStatus.VERIFIED, 0, 50));
        Page<OrganizationRow> everything = TestRoles.as("ADMIN", () -> service.list(null, 0, 1));

        assertThat(suspended.getContent()).extracting(OrganizationRow::id).contains(toSuspend.getOrganization().getId());
        OrganizationRow row = suspended.getContent().stream().filter(r -> r.id().equals(toSuspend.getOrganization().getId())).findFirst().orElseThrow();
        assertThat(row.statusReason()).isEqualTo("Pause");
        assertThat(row.decidedByName()).isEqualTo(admin.getDisplayName());
        OrganizationRow mine = verifiedPage.getContent().stream().filter(r -> r.id().equals(verified.getOrganization().getId())).findFirst().orElseThrow();
        assertThat(mine.users()).isEqualTo(2);
        assertThat(mine.activeReservations()).isEqualTo(1);
        assertThat(everything.getContent()).hasSize(1);
        assertThat(everything.getTotalElements()).isGreaterThan(1);
    }

    // ---------- who may do it ----------

    @Test
    void onlyActiveAdministratorsMayDecide() {
        User member = saveRecipient(VerificationStatus.VERIFIED);
        User donorUser = saveUser(Role.DONOR);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);
        Long id = member.getOrganization().getId();

        for (String role : new String[]{"DONOR", "RECIPIENT", "VOLUNTEER"}) {
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.suspend(id, admin.getId(), "x"))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.reinstate(id, admin.getId()))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.reject(id, admin.getId(), "x"))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.list(null, 0, 10))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
        }
        assertThatThrownBy(() -> asAdmin(() -> service.suspend(id, donorUser.getId(), "x"))).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> asAdmin(() -> service.suspend(id, disabledAdmin.getId(), "x"))).isInstanceOf(AccessDeniedException.class);
        assertThat(reload(member.getOrganization()).getVerificationStatus()).isEqualTo(VerificationStatus.VERIFIED);
        assertThat(BigDecimal.ONE).isNotNull();
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> ReservationConflictException.class.getName());
    }
}
