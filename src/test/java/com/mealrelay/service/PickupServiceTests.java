package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.HandoverCode;
import com.mealrelay.dto.HandoverPreview;
import com.mealrelay.dto.PickupTaskView;
import com.mealrelay.dto.PickupView;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DeliveryConfirmation;
import com.mealrelay.entity.DeliveryStatus;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.HandoverToken;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.DeliveryConfirmationRepository;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.HandoverTokenRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Volunteer pickups, self-collection and the QR handover against the real database. Each call runs with the
 * role of the person making it (see {@link #as}), because the service checks both the role and the user.
 */
class PickupServiceTests extends IntegrationTestBase {

    private static final String BASE = "https://app.test";

    @Autowired
    private PickupService service;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private DonationReservationRepository reservations;
    @Autowired
    private PickupAssignmentRepository assignments;
    @Autowired
    private HandoverTokenRepository tokenRepository;
    @Autowired
    private DeliveryConfirmationRepository deliveries;
    @Autowired
    private JdbcTemplate jdbc;
    @PersistenceContext
    private EntityManager entityManager;

    private User donor;

    /** A reserved donation: who holds it, which donation, which reservation. */
    private record Reserved(User recipient, Long donationId, Long reservationId) {
    }

    // ---------- helpers ----------

    private <T> T as(String role, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + role));
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private void run(String role, Runnable action) {
        as(role, () -> {
            action.run();
            return null;
        });
    }

    private PickupConflictException conflict(String role, Runnable action) {
        return org.junit.jupiter.api.Assertions.assertThrows(PickupConflictException.class, () -> run(role, action));
    }

    private Reserved reservedBy(User recipient) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        Long donationId = donation.getId();
        ReservationView made = as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        return new Reserved(recipient, donationId, made.id());
    }

    private Reserved reserved() {
        return reservedBy(saveRecipient(VerificationStatus.VERIFIED));
    }

    private User volunteer() {
        return saveUser(Role.VOLUNTEER);
    }

    private PickupView accept(User volunteer, Reserved r) {
        return as("VOLUNTEER", () -> service.accept(volunteer.getId(), r.reservationId()));
    }

    private PickupView pickedUp(User volunteer, Long assignmentId) {
        return as("VOLUNTEER", () -> service.markPickedUp(volunteer.getId(), assignmentId));
    }

    private HandoverCode code(User volunteer, Long assignmentId) {
        return as("VOLUNTEER", () -> service.createHandoverCode(volunteer.getId(), assignmentId, BASE));
    }

    private PickupView confirm(User recipient, String token, String quantity) {
        return as("RECIPIENT", () -> service.confirmHandover(recipient.getId(), token,
                quantity == null ? null : new BigDecimal(quantity), "all good"));
    }

    /** Accept, pick up and make a code: a volunteer delivery that is on its way. */
    private PickupView onTheWay(User volunteer, Reserved r) {
        PickupView accepted = accept(volunteer, r);
        return pickedUp(volunteer, accepted.id());
    }

    private DonationStatus donationStatus(Long donationId) {
        donationRepository.flush();
        entityManager.clear();
        return donationRepository.findById(donationId).orElseThrow().getStatus();
    }

    private ReservationStatus reservationStatus(Long reservationId) {
        reservations.flush();
        entityManager.clear();
        return reservations.findById(reservationId).orElseThrow().getStatus();
    }

    private List<String> auditActions() {
        auditLogs.flush();
        return auditLogs.findAll().stream().map(AuditLog::getAction).toList();
    }

    private User colleagueOf(User recipient) {
        User colleague = new User(uniqueEmail("colleague"), passwordEncoder.encode(PASSWORD), "Colleague", Role.RECIPIENT);
        colleague.setOrganization(recipient.getOrganization());
        return users.saveAndFlush(colleague);
    }

    private void passDeadline(Long donationId) {
        FoodDonation donation = donationRepository.findById(donationId).orElseThrow();
        donation.setPickupDeadline(Instant.now().minus(30, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(donation);
    }

    // ---------- accepting ----------

    @Test
    void aVolunteerAcceptsAnOpenPickupAndSeesTheAddresses() {
        Reserved r = reserved();
        User volunteer = volunteer();

        PickupView view = accept(volunteer, r);

        assertThat(view.status()).isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(view.transportMode()).isEqualTo(TransportMode.VOLUNTEER);
        assertThat(view.volunteerName()).isEqualTo(volunteer.getDisplayName());
        assertThat(view.pickupAddressLine()).isEqualTo("1 Test Street");
        assertThat(view.deliveryAddressLine()).isEqualTo("1 Main Street");
        assertThat(view.canMarkPickedUp()).isTrue();
        assertThat(view.canCancel()).isTrue();
        assertThat(view.canMarkFailed()).isTrue();
        assertThat(view.canCreateHandoverCode()).isFalse();
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.RESERVED);
        assertThat(auditActions()).contains("PICKUP_ASSIGNED");
    }

    @Test
    void acceptingTwiceAsTheSameVolunteerReturnsTheSamePickup() {
        Reserved r = reserved();
        User volunteer = volunteer();

        PickupView first = accept(volunteer, r);
        PickupView second = accept(volunteer, r);

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(r.reservationId())).hasSize(1);
    }

    @Test
    void aSecondVolunteerIsToldItWasTaken() {
        Reserved r = reserved();
        accept(volunteer(), r);
        User late = volunteer();

        assertThat(conflict("VOLUNTEER", () -> service.accept(late.getId(), r.reservationId())).getReason())
                .isEqualTo(Reason.ALREADY_TAKEN);
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(r.reservationId())).hasSize(1);
    }

    @Test
    void theBoardListsOnlyUnclaimedReservedPickupsWithCitiesNotAddresses() {
        User volunteer = volunteer();
        Reserved open = reserved();
        Reserved taken = reserved();
        accept(volunteer(), taken);
        Reserved released = reserved();
        run("RECIPIENT", () -> reservationService.cancel(released.recipient().getId(), released.reservationId(), "no"));
        Reserved late = reserved();
        passDeadline(late.donationId());

        List<PickupTaskView> board = as("VOLUNTEER", () -> service.openTasks(volunteer.getId(), 0, 50)).getContent();

        assertThat(board).extracting(PickupTaskView::reservationId).contains(open.reservationId())
                .doesNotContain(taken.reservationId(), released.reservationId(), late.reservationId());
        PickupTaskView task = board.stream().filter(t -> t.reservationId().equals(open.reservationId())).findFirst().orElseThrow();
        assertThat(task.pickupCity()).isEqualTo("Pune");
        assertThat(task.deliveryCity()).isEqualTo("Pune");
        assertThat(task.toString()).doesNotContain("Test Street").doesNotContain("Main Street");
    }

    @Test
    void mostUrgentPickupsComeFirst() {
        User volunteer = volunteer();
        Reserved later = reserved();
        Reserved sooner = reserved();
        FoodDonation donation = donationRepository.findById(sooner.donationId()).orElseThrow();
        donation.setPickupDeadline(Instant.now().plus(30, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(donation);

        List<Long> order = as("VOLUNTEER", () -> service.openTasks(volunteer.getId(), 0, 50)).getContent().stream()
                .map(PickupTaskView::reservationId).toList();

        assertThat(order.indexOf(sooner.reservationId())).isLessThan(order.indexOf(later.reservationId()));
    }

    @Test
    void aVolunteerCannotHoldMoreThanTheLimit() {
        User volunteer = volunteer();
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        for (int i = 0; i < 3; i++) {
            accept(volunteer, reservedBy(recipient));
        }
        Reserved fourth = reservedBy(recipient);

        assertThat(conflict("VOLUNTEER", () -> service.accept(volunteer.getId(), fourth.reservationId())).getReason())
                .isEqualTo(Reason.LIMIT_REACHED);
        assertThat(as("VOLUNTEER", () -> service.activeCount(volunteer.getId()))).isEqualTo(3);
    }

    @Test
    void finishedPickupsDoNotCountAgainstTheLimit() {
        User volunteer = volunteer();
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        for (int i = 0; i < 3; i++) {
            PickupView view = accept(volunteer, reservedBy(recipient));
            run("VOLUNTEER", () -> service.cancel(volunteer.getId(), view.id(), null));
        }

        PickupView again = accept(volunteer, reservedBy(recipient));

        assertThat(again.status()).isEqualTo(AssignmentStatus.ASSIGNED);
    }

    @Test
    void aPickupPastItsDeadlineCannotBeAccepted() {
        Reserved r = reserved();
        passDeadline(r.donationId());
        User volunteer = volunteer();

        assertThat(conflict("VOLUNTEER", () -> service.accept(volunteer.getId(), r.reservationId())).getReason())
                .isEqualTo(Reason.DEADLINE_PASSED);
    }

    @Test
    void aReleasedReservationCannotBeAccepted() {
        Reserved r = reserved();
        run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "changed our mind"));
        User volunteer = volunteer();

        assertThat(conflict("VOLUNTEER", () -> service.accept(volunteer.getId(), r.reservationId())).getReason())
                .isEqualTo(Reason.NOT_AVAILABLE);
    }

    @Test
    void anUnknownReservationIsNotFound() {
        User volunteer = volunteer();

        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.accept(volunteer.getId(), 999_999_999L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void onlyEnabledVolunteersMayTakePickups() {
        Reserved r = reserved();
        User recipientAccount = saveRecipient(VerificationStatus.VERIFIED);
        User disabled = volunteer();
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);

        // wrong role in the session
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.accept(recipientAccount.getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.accept(volunteer().getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        // right role in the session, but the user is a recipient or is disabled
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.accept(recipientAccount.getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.accept(disabled.getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(r.reservationId())).isEmpty();
    }

    // ---------- recipient collects it themselves ----------

    @Test
    void theRecipientCanCollectItselfAndTheBoardNoLongerOffersIt() {
        Reserved r = reserved();
        User volunteer = volunteer();

        PickupView view = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));

        assertThat(view.transportMode()).isEqualTo(TransportMode.RECIPIENT_TRANSPORT);
        assertThat(view.volunteerName()).isNull();
        assertThat(view.canMarkPickedUp()).isTrue();
        assertThat(as("VOLUNTEER", () -> service.openTasks(volunteer.getId(), 0, 50)).getContent())
                .extracting(PickupTaskView::reservationId).doesNotContain(r.reservationId());
        assertThat(conflict("VOLUNTEER", () -> service.accept(volunteer.getId(), r.reservationId())).getReason())
                .isEqualTo(Reason.ALREADY_TAKEN);
        assertThat(auditActions()).contains("PICKUP_SELF_COLLECTION");
    }

    @Test
    void selfCollectionIsIdempotentAndAColleagueGetsTheSameOne() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());

        PickupView first = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));
        PickupView second = as("RECIPIENT", () -> service.arrangeSelfCollection(colleague.getId(), r.reservationId()));

        assertThat(second.id()).isEqualTo(first.id());
    }

    @Test
    void selfCollectionIsRefusedWhenAVolunteerAlreadyHasIt() {
        Reserved r = reserved();
        accept(volunteer(), r);

        assertThat(conflict("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()))
                .getReason()).isEqualTo(Reason.ALREADY_TAKEN);
    }

    @Test
    void onlyTheReservingOrganizationMayArrangeSelfCollection() {
        Reserved r = reserved();
        User other = saveRecipient(VerificationStatus.VERIFIED);
        User unverified = saveRecipient(VerificationStatus.PENDING);

        assertThatThrownBy(() -> run("RECIPIENT", () -> service.arrangeSelfCollection(other.getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.arrangeSelfCollection(unverified.getId(), r.reservationId())))
                .isInstanceOf(OrganizationNotVerifiedException.class);
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(r.reservationId())).isEmpty();
    }

    @Test
    void cancellingSelfCollectionPutsThePickupBackOnTheBoard() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView view = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));

        run("RECIPIENT", () -> service.cancel(r.recipient().getId(), view.id(), null));

        assertThat(as("VOLUNTEER", () -> service.openTasks(volunteer.getId(), 0, 50)).getContent())
                .extracting(PickupTaskView::reservationId).contains(r.reservationId());
    }

    // ---------- picking up ----------

    @Test
    void markingPickedUpMovesTheDonationAndRecordsTheTime() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);

        PickupView view = pickedUp(volunteer, accepted.id());

        assertThat(view.status()).isEqualTo(AssignmentStatus.PICKED_UP);
        assertThat(view.pickedUpAt()).isNotNull();
        assertThat(view.canMarkPickedUp()).isFalse();
        assertThat(view.canCancel()).isFalse();
        assertThat(view.canCreateHandoverCode()).isTrue();
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(auditActions()).contains("PICKUP_PICKED_UP");
    }

    @Test
    void onlyTheCarrierMayMarkPickedUp() {
        Reserved r = reserved();
        User volunteer = volunteer();
        User otherVolunteer = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThatThrownBy(() -> pickedUp(otherVolunteer, accepted.id())).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.markPickedUp(r.recipient().getId(), accepted.id())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.RESERVED);
    }

    @Test
    void markingPickedUpTwiceIsAnInvalidMove() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);
        pickedUp(volunteer, accepted.id());

        assertThat(conflict("VOLUNTEER", () -> service.markPickedUp(volunteer.getId(), accepted.id())).getReason())
                .isEqualTo(Reason.INVALID_STATE);
    }

    @Test
    void foodCannotBePickedUpAfterItsDeadline() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);
        passDeadline(r.donationId());

        assertThat(conflict("VOLUNTEER", () -> service.markPickedUp(volunteer.getId(), accepted.id())).getReason())
                .isEqualTo(Reason.DEADLINE_PASSED);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.RESERVED);
    }

    // ---------- cancelling ----------

    @Test
    void aVolunteerWhoWithdrawsPutsThePickupBackAndAnotherVolunteerCanTakeIt() {
        Reserved r = reserved();
        User first = volunteer();
        User second = volunteer();
        PickupView accepted = accept(first, r);

        PickupView cancelled = as("VOLUNTEER", () -> service.cancel(first.getId(), accepted.id(), null));
        PickupView again = accept(second, r);

        assertThat(cancelled.status()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(cancelled.closedReason()).isEqualTo("The volunteer withdrew");
        assertThat(cancelled.closedByName()).isEqualTo(first.getDisplayName());
        assertThat(cancelled.pickupAddressLine()).as("a closed pickup hides the address from its volunteer").isNull();
        assertThat(again.id()).isNotEqualTo(accepted.id());
        assertThat(assignments.findByReservationIdOrderByAssignedAtAsc(r.reservationId()))
                .extracting(a -> a.getStatus()).containsExactly(AssignmentStatus.CANCELLED, AssignmentStatus.ASSIGNED);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(auditActions()).contains("PICKUP_CANCELLED");
    }

    @Test
    void theRecipientMustGiveAReasonToRemoveAVolunteerButTheVolunteerNeednt() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThat(conflict("RECIPIENT", () -> service.cancel(r.recipient().getId(), accepted.id(), "  ")).getReason())
                .isEqualTo(Reason.INVALID_REASON);
        PickupView done = as("RECIPIENT", () -> service.cancel(r.recipient().getId(), accepted.id(), "No answer on the phone"));

        assertThat(done.status()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(done.closedReason()).isEqualTo("No answer on the phone");
        assertThat(done.closedByName()).isEqualTo(r.recipient().getDisplayName());
    }

    @Test
    void theDonorAndAnAdminMayAlsoCancelBeforePickupWithAReason() {
        Reserved a = reserved();
        Reserved b = reserved();
        PickupView forDonor = accept(volunteer(), a);
        PickupView forAdmin = accept(volunteer(), b);
        User admin = saveUser(Role.ADMIN);

        assertThat(as("DONOR", () -> service.cancel(donor.getId(), forDonor.id(), "Closing early")).status())
                .isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(as("ADMIN", () -> service.cancel(admin.getId(), forAdmin.id(), "Reported problem")).status())
                .isEqualTo(AssignmentStatus.CANCELLED);
    }

    @Test
    void strangersCannotCancelAPickup() {
        Reserved r = reserved();
        PickupView accepted = accept(volunteer(), r);
        User otherVolunteer = volunteer();
        User otherRecipient = saveRecipient(VerificationStatus.VERIFIED);
        User otherDonor = saveUser(Role.DONOR);

        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.cancel(otherVolunteer.getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.cancel(otherRecipient.getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.cancel(otherDonor.getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(assignments.findById(accepted.id()).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
    }

    @Test
    void cancellingTwiceIsHarmlessForTheSamePersonAndReportedForAnother() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);
        run("VOLUNTEER", () -> service.cancel(volunteer.getId(), accepted.id(), null));

        PickupView again = as("VOLUNTEER", () -> service.cancel(volunteer.getId(), accepted.id(), null));

        assertThat(again.status()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(conflict("RECIPIENT", () -> service.cancel(r.recipient().getId(), accepted.id(), "late")).getReason())
                .isEqualTo(Reason.ALREADY_CLOSED);
    }

    @Test
    void collectedFoodCannotBeCancelled() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);

        assertThat(conflict("VOLUNTEER", () -> service.cancel(volunteer.getId(), onTheWay.id(), null)).getReason())
                .isEqualTo(Reason.INVALID_STATE);
        assertThat(assignments.findById(onTheWay.id()).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.PICKED_UP);
    }

    @Test
    void anOverlongReasonIsRefused() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThat(conflict("VOLUNTEER", () -> service.cancel(volunteer.getId(), accepted.id(), "x".repeat(501))).getReason())
                .isEqualTo(Reason.INVALID_REASON);
    }

    // ---------- failing ----------

    @Test
    void failingBeforePickupKeepsTheReservationAndReopensTheBoard() {
        Reserved r = reserved();
        User volunteer = volunteer();
        User other = volunteer();
        PickupView accepted = accept(volunteer, r);

        PickupView failed = as("VOLUNTEER", () -> service.fail(volunteer.getId(), accepted.id(), "Donor was not there"));

        assertThat(failed.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(failed.closedReason()).isEqualTo("Donor was not there");
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.RESERVED);
        assertThat(accept(other, r).status()).as("reassigned to another volunteer").isEqualTo(AssignmentStatus.ASSIGNED);
        assertThat(auditActions()).contains("PICKUP_FAILED");
    }

    @Test
    void failingAfterPickupClosesTheReservationAndExpiresTheDonation() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);

        PickupView failed = as("VOLUNTEER", () -> service.fail(volunteer.getId(), onTheWay.id(), "Recipient closed"));

        assertThat(failed.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(reservations.findById(r.reservationId()).orElseThrow().getCloseReason())
                .startsWith("Delivery failed: Recipient closed");
        assertThat(conflict("VOLUNTEER", () -> service.accept(volunteer.getId(), r.reservationId())).getReason())
                .isEqualTo(Reason.NOT_AVAILABLE);
    }

    @Test
    void failingNeedsAReasonAndTheRightPerson() {
        Reserved r = reserved();
        User volunteer = volunteer();
        User other = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThat(conflict("VOLUNTEER", () -> service.fail(volunteer.getId(), accepted.id(), " ")).getReason())
                .isEqualTo(Reason.INVALID_REASON);
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.fail(other.getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.fail(r.recipient().getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.fail(donor.getId(), accepted.id(), "x")))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(assignments.findById(accepted.id()).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.ASSIGNED);
    }

    @Test
    void anAdminCanFailAPickup() {
        Reserved r = reserved();
        PickupView accepted = accept(volunteer(), r);
        User admin = saveUser(Role.ADMIN);

        PickupView failed = as("ADMIN", () -> service.fail(admin.getId(), accepted.id(), "Volunteer unreachable"));

        assertThat(failed.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(failed.closedByName()).isEqualTo(admin.getDisplayName());
    }

    @Test
    void aClosedPickupCannotBeFailedByAnotherPerson() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);
        run("VOLUNTEER", () -> service.cancel(volunteer.getId(), accepted.id(), null));
        User admin = saveUser(Role.ADMIN);

        assertThat(conflict("ADMIN", () -> service.fail(admin.getId(), accepted.id(), "x")).getReason())
                .isEqualTo(Reason.ALREADY_CLOSED);
    }

    // ---------- the QR handover ----------

    @Test
    void theWholeVolunteerJourneyEndsWithTheRecipientConfirmingTheHandover() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        HandoverCode code = code(volunteer, onTheWay.id());
        String token = QrTestSupport.tokenOf(code.link());

        PickupView done = confirm(r.recipient(), token, "4.5");

        assertThat(done.status()).isEqualTo(AssignmentStatus.DELIVERED);
        assertThat(done.deliveredAt()).isNotNull();
        assertThat(done.deliveredQuantity()).isEqualByComparingTo("4.5");
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.COMPLETED);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.FULFILLED);
        DeliveryConfirmation confirmation = deliveries.findByAssignmentId(onTheWay.id()).orElseThrow();
        assertThat(confirmation.getStatus()).isEqualTo(DeliveryStatus.CONFIRMED);
        assertThat(confirmation.getDeliveredQuantity()).isEqualByComparingTo("4.5");
        assertThat(confirmation.getConfirmedBy().getId()).isEqualTo(r.recipient().getId());
        assertThat(confirmation.getNotes()).isEqualTo("all good");
        assertThat(tokenRepository.findByTokenHash(HandoverTokens.hash(token)).orElseThrow().getUsedAt()).isNotNull();
        assertThat(auditActions()).contains("PICKUP_ASSIGNED", "PICKUP_PICKED_UP", "HANDOVER_CODE_CREATED", "HANDOVER_CONFIRMED");
    }

    @Test
    void theCodeCanBeUsedOnlyOnce() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());
        confirm(r.recipient(), token, "5");

        assertThat(conflict("RECIPIENT", () -> service.confirmHandover(r.recipient().getId(), token, BigDecimal.ONE, null))
                .getReason()).isEqualTo(Reason.TOKEN_USED);
        assertThat(deliveries.count()).isEqualTo(1);
    }

    @Test
    void aNewCodeReplacesTheOldOne() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        String oldToken = QrTestSupport.tokenOf(code(volunteer, onTheWay.id()).link());
        String newToken = QrTestSupport.tokenOf(code(volunteer, onTheWay.id()).link());

        assertThat(newToken).isNotEqualTo(oldToken);
        assertThat(conflict("RECIPIENT", () -> service.confirmHandover(r.recipient().getId(), oldToken, BigDecimal.ONE, null))
                .getReason()).isEqualTo(Reason.TOKEN_INVALID);
        assertThat(confirm(r.recipient(), newToken, "5").status()).isEqualTo(AssignmentStatus.DELIVERED);
    }

    @Test
    void anExpiredCodeIsRefused() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay.id()).link());
        entityManager.flush();
        jdbc.update("update handover_tokens set expires_at = now() - interval '1 minute' where assignment_id = ?",
                onTheWay.id());
        entityManager.clear();

        assertThat(conflict("RECIPIENT", () -> service.confirmHandover(r.recipient().getId(), token, BigDecimal.ONE, null))
                .getReason()).isEqualTo(Reason.TOKEN_EXPIRED);
        assertThat(conflict("RECIPIENT", () -> service.previewHandover(r.recipient().getId(), token)).getReason())
                .isEqualTo(Reason.TOKEN_EXPIRED);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void theCodeLivesForTheConfiguredTime() {
        Reserved r = reserved();
        User volunteer = volunteer();
        HandoverCode code = code(volunteer, onTheWay(volunteer, r).id());

        long minutes = ChronoUnit.MINUTES.between(java.time.LocalDateTime.now(zone()), code.expiresAt());

        assertThat(minutes).isBetween(28L, 30L);
    }

    @Test
    void anotherOrganizationCannotUseOrEvenLearnAboutTheCode() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());
        User other = saveRecipient(VerificationStatus.VERIFIED);

        assertThat(conflict("RECIPIENT", () -> service.confirmHandover(other.getId(), token, BigDecimal.ONE, null)).getReason())
                .isEqualTo(Reason.TOKEN_INVALID);
        assertThat(conflict("RECIPIENT", () -> service.previewHandover(other.getId(), token)).getReason())
                .isEqualTo(Reason.TOKEN_INVALID);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void aColleagueInTheSameOrganizationMayConfirm() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());
        User colleague = colleagueOf(r.recipient());

        PickupView done = as("RECIPIENT", () -> service.confirmHandover(colleague.getId(), token, new BigDecimal("5"), null));

        assertThat(done.status()).isEqualTo(AssignmentStatus.DELIVERED);
    }

    @Test
    void guessedOrMalformedCodesAreRefusedWithoutADatabaseLookup() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        for (String bad : new String[]{null, "", "abc", "x".repeat(43), HandoverTokens.newToken(), "../" + "x".repeat(40)}) {
            assertThat(conflict("RECIPIENT", () -> service.confirmHandover(recipient.getId(), bad, BigDecimal.ONE, null))
                    .getReason()).as(String.valueOf(bad)).isEqualTo(Reason.TOKEN_INVALID);
            assertThat(conflict("RECIPIENT", () -> service.previewHandover(recipient.getId(), bad)).getReason())
                    .as(String.valueOf(bad)).isEqualTo(Reason.TOKEN_INVALID);
        }
    }

    @Test
    void onlyVerifiedRecipientsMayUseACode() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());
        User unverified = saveRecipient(VerificationStatus.PENDING);

        assertThatThrownBy(() -> run("RECIPIENT", () -> service.confirmHandover(unverified.getId(), token, BigDecimal.ONE, null)))
                .isInstanceOf(OrganizationNotVerifiedException.class);
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.confirmHandover(volunteer.getId(), token, BigDecimal.ONE, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.previewHandover(donor.getId(), token)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void previewingShowsTheHandoverButChangesNothing() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay.id()).link());

        HandoverPreview preview = as("RECIPIENT", () -> service.previewHandover(r.recipient().getId(), token));
        as("RECIPIENT", () -> service.previewHandover(r.recipient().getId(), token));

        assertThat(preview.assignmentId()).isEqualTo(onTheWay.id());
        assertThat(preview.volunteerName()).isEqualTo(volunteer.getDisplayName());
        assertThat(preview.listedQuantity()).isEqualByComparingTo("5");
        assertThat(tokenRepository.findByTokenHash(HandoverTokens.hash(token)).orElseThrow().getUsedAt()).isNull();
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void aCodeNeedsAVolunteerPickupThatIsOnItsWay() {
        Reserved r = reserved();
        User volunteer = volunteer();
        User other = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThat(conflict("VOLUNTEER", () -> service.createHandoverCode(volunteer.getId(), accepted.id(), BASE)).getReason())
                .isEqualTo(Reason.INVALID_STATE);
        pickedUp(volunteer, accepted.id());
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.createHandoverCode(other.getId(), accepted.id(), BASE)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.createHandoverCode(r.recipient().getId(), accepted.id(), BASE)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aCodeStopsWorkingOnceTheDeliveryHasFailed() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay.id()).link());
        run("VOLUNTEER", () -> service.fail(volunteer.getId(), onTheWay.id(), "Road closed"));

        assertThat(conflict("RECIPIENT", () -> service.confirmHandover(r.recipient().getId(), token, BigDecimal.ONE, null))
                .getReason()).isIn(Reason.INVALID_STATE, Reason.NOT_AVAILABLE);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
    }

    @Test
    void theTokenIsStoredOnlyAsAHashAndNeverAudited() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());
        entityManager.flush();

        assertThat(jdbc.queryForObject("select count(*) from handover_tokens where token_hash = ?", Long.class, token))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from handover_tokens where token_hash = ?", Long.class,
                HandoverTokens.hash(token))).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where details like ?", Long.class,
                "%" + token + "%")).isZero();
    }

    @Test
    void theQrCodeHoldsOnlyAnUnguessableLinkNothingAboutPeopleOrFood() throws Exception {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);

        HandoverCode code = code(volunteer, onTheWay.id());
        String text = QrTestSupport.decode(code.qrImage());

        assertThat(text).isEqualTo(code.link());
        assertThat(text).matches("https://app\\.test/recipient/handover#[A-Za-z0-9_-]{43}");
        assertThat(text).doesNotContain(onTheWay.donationTitle()).doesNotContain(volunteer.getEmail())
                .doesNotContain(volunteer.getDisplayName()).doesNotContain(r.recipient().getEmail())
                .doesNotContain("Test Street").doesNotContain(String.valueOf(onTheWay.id()) + "/");
    }

    // ---------- quantity ----------

    @Test
    void theReceivedQuantityMustBeSensible() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());

        for (String bad : new String[]{null, "0", "-1", "5.001", "100", "1.2345"}) {
            assertThat(conflict("RECIPIENT", () -> service.confirmHandover(r.recipient().getId(), token,
                    bad == null ? null : new BigDecimal(bad), null)).getReason())
                    .as(String.valueOf(bad)).isEqualTo(Reason.INVALID_QUANTITY);
        }
        // nothing was consumed by the refused attempts
        assertThat(tokenRepository.findByTokenHash(HandoverTokens.hash(token)).orElseThrow().getUsedAt()).isNull();
        assertThat(confirm(r.recipient(), token, "3.25").deliveredQuantity()).isEqualByComparingTo("3.25");
    }

    @Test
    void theExactListedQuantityIsAccepted() {
        Reserved r = reserved();
        User volunteer = volunteer();
        String token = QrTestSupport.tokenOf(code(volunteer, onTheWay(volunteer, r).id()).link());

        assertThat(confirm(r.recipient(), token, "5.000").deliveredQuantity()).isEqualByComparingTo("5");
    }

    // ---------- recipient collects itself: confirming delivery ----------

    @Test
    void whenTheRecipientCollectsItselfItConfirmsDeliveryDirectly() {
        Reserved r = reserved();
        PickupView arranged = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));
        as("RECIPIENT", () -> service.markPickedUp(r.recipient().getId(), arranged.id()));

        PickupView done = as("RECIPIENT",
                () -> service.confirmSelfDelivery(r.recipient().getId(), arranged.id(), new BigDecimal("4"), null));

        assertThat(done.status()).isEqualTo(AssignmentStatus.DELIVERED);
        assertThat(done.deliveredQuantity()).isEqualByComparingTo("4");
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.COMPLETED);
        assertThat(reservationStatus(r.reservationId())).isEqualTo(ReservationStatus.FULFILLED);
        assertThat(auditActions()).contains("DELIVERY_CONFIRMED_SELF");
    }

    @Test
    void selfDeliveryNeedsThePickupFirstAndTheRightQuantity() {
        Reserved r = reserved();
        PickupView arranged = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));

        assertThat(conflict("RECIPIENT", () -> service.confirmSelfDelivery(r.recipient().getId(), arranged.id(), BigDecimal.ONE, null))
                .getReason()).isEqualTo(Reason.INVALID_STATE);
        as("RECIPIENT", () -> service.markPickedUp(r.recipient().getId(), arranged.id()));
        assertThat(conflict("RECIPIENT", () -> service.confirmSelfDelivery(r.recipient().getId(), arranged.id(), null, null))
                .getReason()).isEqualTo(Reason.INVALID_QUANTITY);
    }

    @Test
    void aVolunteerDeliveryCannotBeConfirmedWithoutTheCode() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);

        assertThatThrownBy(() -> run("RECIPIENT",
                () -> service.confirmSelfDelivery(r.recipient().getId(), onTheWay.id(), BigDecimal.ONE, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void aSelfCollectionCanFailAfterPickupToo() {
        Reserved r = reserved();
        PickupView arranged = as("RECIPIENT", () -> service.arrangeSelfCollection(r.recipient().getId(), r.reservationId()));
        as("RECIPIENT", () -> service.markPickedUp(r.recipient().getId(), arranged.id()));

        PickupView failed = as("RECIPIENT", () -> service.fail(r.recipient().getId(), arranged.id(), "Van broke down"));

        assertThat(failed.status()).isEqualTo(AssignmentStatus.FAILED);
        assertThat(donationStatus(r.donationId())).isEqualTo(DonationStatus.EXPIRED);
    }

    // ---------- who sees what ----------

    @Test
    void theDonorSeesThePickupAddressButNotTheRecipientsAddress() {
        Reserved r = reserved();
        PickupView accepted = accept(volunteer(), r);

        PickupView seen = as("DONOR", () -> service.get(donor.getId(), accepted.id()));

        assertThat(seen.pickupAddressLine()).isEqualTo("1 Test Street");
        assertThat(seen.deliveryAddressLine()).isNull();
        assertThat(seen.deliveryCity()).isEqualTo("Pune");
        assertThat(seen.canCancel()).isTrue();
        assertThat(seen.canMarkPickedUp()).isFalse();
        assertThat(seen.canMarkFailed()).isFalse();
    }

    @Test
    void theRecipientSeesItsOwnAddressAndThePickupAddressWhileTheCollectionIsOpen() {
        Reserved r = reserved();
        PickupView accepted = accept(volunteer(), r);

        PickupView seen = as("RECIPIENT", () -> service.get(r.recipient().getId(), accepted.id()));

        assertThat(seen.deliveryAddressLine()).isEqualTo("1 Main Street");
        assertThat(seen.pickupAddressLine()).isEqualTo("1 Test Street");
        assertThat(seen.canMarkPickedUp()).isFalse();
        assertThat(seen.canCancel()).isTrue();
    }

    @Test
    void whenAPickupIsClosedTheVolunteerNoLongerSeesAnyAddress() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);
        run("VOLUNTEER", () -> service.cancel(volunteer.getId(), accepted.id(), null));

        PickupView seen = as("VOLUNTEER", () -> service.get(volunteer.getId(), accepted.id()));

        assertThat(seen.pickupAddressLine()).isNull();
        assertThat(seen.deliveryAddressLine()).isNull();
        assertThat(seen.donorPhone()).isNull();
        assertThat(seen.recipientPhone()).isNull();
    }

    @Test
    void phoneNumbersAreSharedOnlyWithThePeopleWhoNeedThem() {
        Organization donorOrganization = organizations.saveAndFlush(
                new Organization("Donor kitchen", OrganizationType.DONOR, "2 Chef Road", "Pune"));
        donorOrganization.setContactPhone("020 1111 1111");
        organizations.saveAndFlush(donorOrganization);
        Reserved r = reserved();
        FoodDonation donation = donationRepository.findById(r.donationId()).orElseThrow();
        donation.setDonorOrganization(donorOrganization);
        donationRepository.saveAndFlush(donation);
        Organization recipientOrganization = organizations.findById(r.recipient().getOrganization().getId()).orElseThrow();
        recipientOrganization.setContactPhone("020 2222 2222");
        organizations.saveAndFlush(recipientOrganization);
        User volunteer = volunteer();
        PickupView accepted = accept(volunteer, r);

        assertThat(accepted.donorPhone()).isEqualTo("020 1111 1111");
        assertThat(accepted.recipientPhone()).isEqualTo("020 2222 2222");
        PickupView forDonor = as("DONOR", () -> service.get(donor.getId(), accepted.id()));
        assertThat(forDonor.recipientPhone()).isEqualTo("020 2222 2222");
        PickupView forRecipient = as("RECIPIENT", () -> service.get(r.recipient().getId(), accepted.id()));
        assertThat(forRecipient.donorPhone()).isEqualTo("020 1111 1111");
    }

    @Test
    void onlyThePartiesToAPickupMayViewIt() {
        Reserved r = reserved();
        PickupView accepted = accept(volunteer(), r);
        User otherVolunteer = volunteer();
        User otherRecipient = saveRecipient(VerificationStatus.VERIFIED);
        User otherDonor = saveUser(Role.DONOR);
        User admin = saveUser(Role.ADMIN);

        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.get(otherVolunteer.getId(), accepted.id())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.get(otherRecipient.getId(), accepted.id())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.get(otherDonor.getId(), accepted.id())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(as("ADMIN", () -> service.get(admin.getId(), accepted.id())).id()).isEqualTo(accepted.id());
        assertThatThrownBy(() -> run("VOLUNTEER", () -> service.get(otherVolunteer.getId(), 999_999_999L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void pickupsAreListedPerReservationAndPerDonationForTheirOwnersOnly() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView first = accept(volunteer, r);
        run("VOLUNTEER", () -> service.cancel(volunteer.getId(), first.id(), null));
        PickupView second = accept(volunteer(), r);
        User otherRecipient = saveRecipient(VerificationStatus.VERIFIED);
        User otherDonor = saveUser(Role.DONOR);

        assertThat(as("RECIPIENT", () -> service.forReservation(r.recipient().getId(), r.reservationId())))
                .extracting(PickupView::id).containsExactly(first.id(), second.id());
        assertThat(as("DONOR", () -> service.forDonation(donor.getId(), r.donationId())))
                .extracting(PickupView::id).containsExactly(first.id(), second.id());
        assertThatThrownBy(() -> run("RECIPIENT", () -> service.forReservation(otherRecipient.getId(), r.reservationId())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> run("DONOR", () -> service.forDonation(otherDonor.getId(), r.donationId())))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aVolunteerSeesOwnPickupsWithOpenOnesFirst() {
        User volunteer = volunteer();
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        PickupView finished = accept(volunteer, reservedBy(recipient));
        run("VOLUNTEER", () -> service.cancel(volunteer.getId(), finished.id(), null));
        PickupView open = accept(volunteer, reservedBy(recipient));

        List<PickupView> mine = as("VOLUNTEER", () -> service.myPickups(volunteer.getId()));

        assertThat(mine).extracting(PickupView::id).containsExactly(open.id(), finished.id());
        assertThat(as("VOLUNTEER", () -> service.myPickups(volunteer().getId()))).isEmpty();
    }

    @Test
    void aReservationWithAnOpenPickupIsStillReservedInTheEyesOfOthers() {
        Reserved r = reserved();
        accept(volunteer(), r);
        User other = saveRecipient(VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> run("RECIPIENT", () -> reservationService.reserve(other.getId(), r.donationId())))
                .hasMessageContaining("reserved");
    }

    @Test
    void theHandoverTokenTableAllowsOnlyOneLiveTokenPerAssignment() {
        Reserved r = reserved();
        User volunteer = volunteer();
        PickupView onTheWay = onTheWay(volunteer, r);
        code(volunteer, onTheWay.id());
        entityManager.flush();

        HandoverToken extra = new HandoverToken(assignments.findById(onTheWay.id()).orElseThrow(),
                HandoverTokens.hash(HandoverTokens.newToken()), users.findById(volunteer.getId()).orElseThrow(),
                Instant.now().plus(10, ChronoUnit.MINUTES));

        assertThatThrownBy(() -> tokenRepository.saveAndFlush(extra))
                .hasMessageContaining("uq_handover_tokens_one_live");
    }
}
