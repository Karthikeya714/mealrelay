package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.AdminViews.ComplaintDetail;
import com.mealrelay.dto.AdminViews.ComplaintRow;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.ComplaintStatus;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidComplaintException;
import com.mealrelay.exception.ResourceNotFoundException;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;

/** Complaints: who may file, validation, idempotence, the admin review workflow, notifications and audit. */
class ComplaintServiceTests extends NotificationTestBase {

    @Autowired
    private ComplaintService service;

    private User admin;

    @BeforeEach
    void admin() {
        admin = saveUser(Role.ADMIN);
    }

    private ComplaintRow file(String role, User user, Long donationId, ComplaintCategory category, String text) {
        return TestRoles.as(role, () -> service.file(user.getId(), donationId, category, text));
    }

    private ComplaintRow review(Long id, ComplaintStatus status, String note) {
        return TestRoles.as("ADMIN", () -> service.review(admin.getId(), id, status, note));
    }

    // ---------- who may file ----------

    @Test
    void theDonorTheReservingOrganizationAndTheVolunteerMayFile() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        User volunteer = volunteer();
        accept(volunteer, r);

        assertThat(file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "From the donor").status()).isEqualTo(ComplaintStatus.OPEN);
        assertThat(file("RECIPIENT", r.recipient(), r.donationId(), ComplaintCategory.OTHER, "From the recipient").status()).isEqualTo(ComplaintStatus.OPEN);
        assertThat(file("RECIPIENT", colleague, r.donationId(), ComplaintCategory.OTHER, "From a colleague").id()).isNotNull();
        assertThat(file("VOLUNTEER", volunteer, r.donationId(), ComplaintCategory.NO_SHOW, "From the volunteer").id()).isNotNull();
    }

    @Test
    void strangersGetTheSameAnswerAsForAMissingDonation() {
        Reserved r = reserved();
        User otherDonor = saveUser(Role.DONOR);
        User otherRecipient = saveRecipient(VerificationStatus.VERIFIED);
        User otherVolunteer = volunteer();

        for (Object[] who : new Object[][]{{"DONOR", otherDonor}, {"RECIPIENT", otherRecipient}, {"VOLUNTEER", otherVolunteer}}) {
            String role = (String) who[0];
            User user = (User) who[1];
            assertThatThrownBy(() -> file(role, user, r.donationId(), ComplaintCategory.OTHER, "Snooping")).as(role)
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> file(role, user, 999_999_999L, ComplaintCategory.OTHER, "Missing")).as(role)
                    .isInstanceOf(ResourceNotFoundException.class);
        }
    }

    @Test
    void anOrganizationThatNeverReservedItCannotComplainAboutIt() {
        Reserved r = reserved();
        TestRoles.run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "released"));
        User never = saveRecipient(VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> file("RECIPIENT", never, r.donationId(), ComplaintCategory.OTHER, "x"))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(file("RECIPIENT", r.recipient(), r.donationId(), ComplaintCategory.OTHER, "I did reserve it once").id()).isNotNull();
    }

    @Test
    void administratorsAndDisabledUsersCannotFile() {
        Reserved r = reserved();
        User disabled = saveUser(Role.DONOR);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);

        assertThatThrownBy(() -> file("ADMIN", admin, r.donationId(), ComplaintCategory.OTHER, "x")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> file("DONOR", disabled, r.donationId(), ComplaintCategory.OTHER, "x")).isInstanceOf(AccessDeniedException.class);
    }

    // ---------- filing rules ----------

    @Test
    void aComplaintNeedsACategoryAndAnHonestLengthDescription() {
        Reserved r = reserved();

        assertThatThrownBy(() -> file("DONOR", donor, r.donationId(), null, "text")).isInstanceOf(InvalidComplaintException.class);
        assertThatThrownBy(() -> file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "   ")).isInstanceOf(InvalidComplaintException.class)
                .hasMessageContaining("describe");
        assertThatThrownBy(() -> file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x".repeat(1001)))
                .isInstanceOf(InvalidComplaintException.class);
        assertThat(file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x".repeat(1000)).id()).isNotNull();
    }

    @Test
    void filingTheSameComplaintTwiceReturnsTheOpenOne() {
        Reserved r = reserved();

        ComplaintRow first = file("DONOR", donor, r.donationId(), ComplaintCategory.FOOD_SAFETY, "It smelled off");
        ComplaintRow again = file("DONOR", donor, r.donationId(), ComplaintCategory.FOOD_SAFETY, "It smelled off");
        ComplaintRow different = file("DONOR", donor, r.donationId(), ComplaintCategory.NO_SHOW, "And nobody came");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(different.id()).isNotEqualTo(first.id());
        assertThat(TestRoles.as("DONOR", () -> service.mine(donor.getId(), 0, 10)).getTotalElements()).isEqualTo(2);
    }

    @Test
    void aClosedComplaintDoesNotBlockANewOneOfTheSameKind() {
        Reserved r = reserved();
        ComplaintRow first = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "Problem");
        review(first.id(), ComplaintStatus.DISMISSED, "Not a problem");

        ComplaintRow second = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "It happened again");

        assertThat(second.id()).isNotEqualTo(first.id());
    }

    @Test
    void aPersonCannotHaveMoreThanTenOpenComplaints() {
        Reserved a = reserved();
        Reserved b = reservedBy(a.recipient());
        for (ComplaintCategory category : ComplaintCategory.values()) {
            file("RECIPIENT", a.recipient(), a.donationId(), category, "A " + category);
            file("RECIPIENT", a.recipient(), b.donationId(), category, "B " + category);
        }

        Reserved c = reservedBy(a.recipient());
        assertThatThrownBy(() -> file("RECIPIENT", a.recipient(), c.donationId(), ComplaintCategory.OTHER, "One too many"))
                .isInstanceOf(InvalidComplaintException.class).hasMessageContaining("10 open");
    }

    // ---------- notifications and audit ----------

    @Test
    void everyActiveAdministratorIsToldAndTheFilingIsAudited() {
        Reserved r = reserved();
        User secondAdmin = saveUser(Role.ADMIN);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);

        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.FOOD_SAFETY, "It smelled off");

        for (User a : List.of(admin, secondAdmin)) {
            List<Notification> told = notificationsOf(a, NotificationType.COMPLAINT_FILED);
            assertThat(told).hasSize(1);
            assertThat(told.get(0).getLinkPath()).isEqualTo("/admin/complaints/" + filed.id());
            assertThat(told.get(0).getMessage()).doesNotContain("It smelled off");
        }
        assertThat(notificationsOf(disabledAdmin, NotificationType.COMPLAINT_FILED)).isEmpty();
        auditLogs.flush();
        List<AuditLog> audits = auditLogs.findAll().stream().filter(a -> a.getAction().equals("COMPLAINT_FILED")).toList();
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getActor().getId()).isEqualTo(donor.getId());
        assertThat(audits.get(0).getDetails()).doesNotContain("It smelled off");
    }

    // ---------- the review workflow ----------

    @Test
    void aComplaintMovesThroughReviewToAResolutionWithANote() {
        Reserved r = reserved();
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.NO_SHOW, "Nobody came");

        ComplaintRow inReview = review(filed.id(), ComplaintStatus.IN_REVIEW, null);
        ComplaintRow resolved = review(filed.id(), ComplaintStatus.RESOLVED, "We spoke to the volunteer and removed them");

        assertThat(inReview.status()).isEqualTo(ComplaintStatus.IN_REVIEW);
        assertThat(resolved.status()).isEqualTo(ComplaintStatus.RESOLVED);
        assertThat(resolved.resolutionNote()).isEqualTo("We spoke to the volunteer and removed them");
        assertThat(resolved.reviewedByName()).isEqualTo(admin.getDisplayName());
        assertThat(resolved.reviewedAt()).isNotNull();
    }

    @Test
    void aFinalDecisionNeedsANoteAndCannotBeChanged() {
        Reserved r = reserved();
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x");

        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.RESOLVED, " ")).isInstanceOf(InvalidComplaintException.class)
                .hasMessageContaining("note");
        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.DISMISSED, null)).isInstanceOf(InvalidComplaintException.class);
        review(filed.id(), ComplaintStatus.DISMISSED, "Not a real problem");

        for (ComplaintStatus again : ComplaintStatus.values()) {
            assertThatThrownBy(() -> review(filed.id(), again, "More")).as(again.name()).isInstanceOf(InvalidComplaintException.class);
        }
    }

    @Test
    void theMovesThatAreNotAllowedAreRefused() {
        Reserved r = reserved();
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x");

        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.OPEN, null)).isInstanceOf(InvalidComplaintException.class);
        assertThatThrownBy(() -> review(filed.id(), null, null)).isInstanceOf(InvalidComplaintException.class);
        review(filed.id(), ComplaintStatus.IN_REVIEW, null);
        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.IN_REVIEW, null)).isInstanceOf(InvalidComplaintException.class);
        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.OPEN, null)).isInstanceOf(InvalidComplaintException.class);
        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.RESOLVED, "x".repeat(1001))).isInstanceOf(InvalidComplaintException.class);
    }

    @Test
    void theReporterIsToldWithTheNoteAndEveryDecisionIsAudited() {
        Reserved r = reserved();
        ComplaintRow filed = file("RECIPIENT", r.recipient(), r.donationId(), ComplaintCategory.WRONG_QUANTITY, "Half was missing");

        review(filed.id(), ComplaintStatus.IN_REVIEW, null);
        review(filed.id(), ComplaintStatus.RESOLVED, "The donor has been reminded to weigh carefully");

        List<Notification> told = notificationsOf(r.recipient(), NotificationType.COMPLAINT_UPDATED);
        assertThat(told).hasSize(2);
        assertThat(told.stream().map(Notification::getMessage).toList()).anyMatch(m -> m.contains("in review"))
                .anyMatch(m -> m.contains("resolved") && m.contains("The donor has been reminded to weigh carefully"));
        assertThat(told.get(0).getLinkPath()).isEqualTo("/complaints");
        auditLogs.flush();
        List<AuditLog> audits = auditLogs.findAll().stream().filter(a -> a.getAction().equals("COMPLAINT_REVIEWED")).toList();
        assertThat(audits).hasSize(2);
        assertThat(audits).allMatch(a -> a.getActor().getId().equals(admin.getId()));
        assertThat(audits.stream().map(AuditLog::getDetails).toList()).containsExactlyInAnyOrder("OPEN -> IN_REVIEW", "IN_REVIEW -> RESOLVED");
    }

    @Test
    void aRefusedReviewNotifiesNobodyAndChangesNothing() {
        Reserved r = reserved();
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x");
        long before = notificationRepository.count();

        assertThatThrownBy(() -> review(filed.id(), ComplaintStatus.RESOLVED, "")).isInstanceOf(InvalidComplaintException.class);

        assertThat(notificationRepository.count()).isEqualTo(before);
        assertThat(TestRoles.as("ADMIN", () -> service.detail(admin.getId(), filed.id())).complaint().status()).isEqualTo(ComplaintStatus.OPEN);
    }

    // ---------- lists and detail ----------

    @Test
    void aPersonSeesOnlyTheirOwnComplaintsWithoutNames() {
        Reserved r = reserved();
        file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "Mine");
        file("RECIPIENT", r.recipient(), r.donationId(), ComplaintCategory.OTHER, "Theirs");

        Page<ComplaintRow> mine = TestRoles.as("DONOR", () -> service.mine(donor.getId(), 0, 10));

        assertThat(mine.getContent()).hasSize(1);
        assertThat(mine.getContent().get(0).description()).isEqualTo("Mine");
        assertThat(mine.getContent().get(0).reporterName()).as("the reporter's own name is not repeated").isNull();
    }

    @Test
    void theAdminListFiltersByStatusOldestFirstAndShowsTheReporter() {
        Reserved r = reserved();
        ComplaintRow first = file("DONOR", donor, r.donationId(), ComplaintCategory.FOOD_SAFETY, "First");
        ComplaintRow second = file("RECIPIENT", r.recipient(), r.donationId(), ComplaintCategory.OTHER, "Second");
        review(second.id(), ComplaintStatus.DISMISSED, "Nothing to do");

        Page<ComplaintRow> open = TestRoles.as("ADMIN", () -> service.list(admin.getId(), EnumSet.of(ComplaintStatus.OPEN, ComplaintStatus.IN_REVIEW), 0, 50));
        Page<ComplaintRow> all = TestRoles.as("ADMIN", () -> service.list(admin.getId(), null, 0, 50));

        assertThat(open.getContent()).extracting(ComplaintRow::id).contains(first.id()).doesNotContain(second.id());
        assertThat(all.getContent()).extracting(ComplaintRow::id).contains(first.id(), second.id());
        assertThat(open.getContent().get(0).reporterName()).contains("@");
    }

    @Test
    void theDetailShowsEveryoneWhoTookPartAndTheHistory() {
        Reserved r = reserved();
        User volunteer = volunteer();
        accept(volunteer, r);
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.BEHAVIOUR, "Rude");
        review(filed.id(), ComplaintStatus.IN_REVIEW, null);

        ComplaintDetail detail = TestRoles.as("ADMIN", () -> service.detail(admin.getId(), filed.id()));

        assertThat(detail.donorName()).contains(donor.getEmail());
        assertThat(detail.recipientOrganizations()).containsExactly(r.recipient().getOrganization().getName());
        assertThat(detail.volunteers()).containsExactly(volunteer.getDisplayName());
        assertThat(detail.donationStatus()).isEqualTo(DonationStatus.RESERVED);
        assertThat(detail.history()).extracting(h -> h.action()).containsExactly("COMPLAINT_FILED", "COMPLAINT_REVIEWED");
    }

    // ---------- who may review ----------

    @Test
    void onlyActiveAdministratorsReviewOrListComplaints() {
        Reserved r = reserved();
        ComplaintRow filed = file("DONOR", donor, r.donationId(), ComplaintCategory.OTHER, "x");
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);

        for (String role : new String[]{"DONOR", "RECIPIENT", "VOLUNTEER"}) {
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.review(admin.getId(), filed.id(), ComplaintStatus.IN_REVIEW, null)))
                    .as(role).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.list(admin.getId(), null, 0, 10))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> service.detail(admin.getId(), filed.id()))).as(role)
                    .isInstanceOf(AccessDeniedException.class);
        }
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.review(donor.getId(), filed.id(), ComplaintStatus.IN_REVIEW, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.review(disabledAdmin.getId(), filed.id(), ComplaintStatus.IN_REVIEW, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> service.review(admin.getId(), 999_999_999L, ComplaintStatus.IN_REVIEW, null)))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
