package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.MatchCriteria;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidDonationStateException;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.exception.ReservationConflictException.Reason;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.test.context.support.WithMockUser;

/** Reserving and releasing against the real database. The session role is RECIPIENT unless a test switches it. */
@WithMockUser(roles = "RECIPIENT")
class ReservationServiceTests extends IntegrationTestBase {

    @Autowired
    private ReservationService service;
    @Autowired
    private MatchingService matching;
    @Autowired
    private DonationService donationService;
    @Autowired
    private DonationReservationRepository reservations;
    @Autowired
    private PickupAssignmentRepository assignments;

    private User donor;

    private FoodDonation available(String title) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        donation.setTitle(title);
        return donationRepository.saveAndFlush(donation);
    }

    private DonationStatus statusOf(Long donationId) {
        donationRepository.flush();
        return donationRepository.findById(donationId).orElseThrow().getStatus();
    }

    private DonationReservation reservation(Long id) {
        reservations.flush();
        return reservations.findById(id).orElseThrow();
    }

    private ReservationConflictException conflictOf(Runnable action) {
        return org.junit.jupiter.api.Assertions.assertThrows(ReservationConflictException.class, action::run);
    }

    /** Runs the action as another role, then restores the test's own session. */
    private void asRole(String role, Runnable action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + role));
        SecurityContextHolder.setContext(context);
        try {
            action.run();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    // ---------- reserve ----------

    @Test
    void reserveClaimsTheDonationAndRecordsWhoDidIt() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        ReservationView view = service.reserve(recipient.getId(), donation.getId());

        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.RESERVED);
        DonationReservation saved = reservation(view.id());
        assertThat(saved.getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(saved.getReservedBy().getId()).isEqualTo(recipient.getId());
        assertThat(saved.getRecipientOrganization().getId()).isEqualTo(recipient.getOrganization().getId());
        assertThat(saved.getClosedAt()).isNull();
        assertThat(view.cancellable()).isTrue();
        assertThat(view.addressVisible()).isTrue();
        assertThat(view.pickupAddressLine()).isEqualTo("1 Test Street");
    }

    @Test
    void reservingIsAuditedWithTheActor() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView view = service.reserve(recipient.getId(), available("Stew").getId());
        auditLogs.flush();

        assertThat(auditLogs.findAll()).filteredOn(log -> log.getAction().equals("RESERVATION_CREATED")
                        && log.getEntityId().equals(view.id()))
                .singleElement().satisfies(log -> assertThat(log.getActor().getId()).isEqualTo(recipient.getId()));
    }

    @Test
    void askingAgainForADonationYouHoldReturnsTheSameReservation() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");

        ReservationView first = service.reserve(recipient.getId(), donation.getId());
        ReservationView second = service.reserve(recipient.getId(), donation.getId());

        assertThat(second.id()).isEqualTo(first.id());
        assertThat(reservations.findByDonationIdOrderByReservedAtAsc(donation.getId())).hasSize(1);
        auditLogs.flush();
        assertThat(auditLogs.findAll()).filteredOn(log -> log.getAction().equals("RESERVATION_CREATED")).hasSize(1);
    }

    @Test
    void aColleagueInTheSameOrganizationAlsoGetsTheExistingReservation() {
        User first = saveRecipient(VerificationStatus.VERIFIED);
        User colleague = users.saveAndFlush(newColleague(first.getOrganization()));
        FoodDonation donation = available("Stew");

        ReservationView mine = service.reserve(first.getId(), donation.getId());
        ReservationView theirs = service.reserve(colleague.getId(), donation.getId());

        assertThat(theirs.id()).isEqualTo(mine.id());
    }

    private User newColleague(Organization organization) {
        User user = new User(uniqueEmail("colleague"), passwordEncoder.encode(PASSWORD), "Colleague", Role.RECIPIENT);
        user.setOrganization(organization);
        return user;
    }

    @Test
    void anotherOrganizationIsToldItWasJustReserved() {
        User winner = saveRecipient(VerificationStatus.VERIFIED);
        User late = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        service.reserve(winner.getId(), donation.getId());

        ReservationConflictException e = conflictOf(() -> service.reserve(late.getId(), donation.getId()));

        assertThat(e.getReason()).isEqualTo(Reason.ALREADY_RESERVED);
        assertThat(e.getMessage()).contains("reserved by another organization");
        assertThat(reservations.findByDonationIdOrderByReservedAtAsc(donation.getId())).hasSize(1);
    }

    @Test
    void donationsThatAreNotAvailableCannotBeReserved() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User otherDonor = saveUser(Role.DONOR);
        for (DonationStatus status : DonationStatus.values()) {
            if (status == DonationStatus.AVAILABLE) {
                continue;
            }
            FoodDonation donation = saveDonation(otherDonor, status);
            if (status == DonationStatus.DRAFT) {
                assertThatThrownBy(() -> service.reserve(recipient.getId(), donation.getId()))
                        .as("DRAFT").isInstanceOf(ResourceNotFoundException.class);
            } else {
                Reason expected = status == DonationStatus.RESERVED ? Reason.ALREADY_RESERVED : Reason.NO_LONGER_AVAILABLE;
                assertThat(conflictOf(() -> service.reserve(recipient.getId(), donation.getId())).getReason())
                        .as(status.name()).isEqualTo(expected);
            }
            assertThat(statusOf(donation.getId())).isEqualTo(status);
        }
        assertThat(reservations.count()).isZero();
    }

    @Test
    void anAvailableDonationPastItsDeadlineIsRejectedAndLeftAlone() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation late = available("Late");
        late.setPickupDeadline(Instant.now().minus(1, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(late);

        ReservationConflictException e = conflictOf(() -> service.reserve(recipient.getId(), late.getId()));

        assertThat(e.getReason()).isEqualTo(Reason.DEADLINE_PASSED);
        assertThat(statusOf(late.getId())).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(reservations.count()).isZero();
    }

    @Test
    void unverifiedOrganizationsCannotReserve() {
        FoodDonation donation = available("Stew");
        for (VerificationStatus status : new VerificationStatus[] {VerificationStatus.PENDING,
                VerificationStatus.REJECTED, VerificationStatus.SUSPENDED}) {
            User recipient = saveRecipient(status);
            assertThatThrownBy(() -> service.reserve(recipient.getId(), donation.getId()))
                    .as(status.name()).isInstanceOf(OrganizationNotVerifiedException.class);
        }
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    void aDisabledRecipientCannotReserve() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        recipient.setEnabled(false);
        users.saveAndFlush(recipient);
        FoodDonation donation = available("Stew");

        assertThatThrownBy(() -> service.reserve(recipient.getId(), donation.getId()))
                .isInstanceOf(OrganizationNotVerifiedException.class);
    }

    @Test
    void donationsThatDoNotSuitTheRecipientAreRejectedWithTheReason() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation cold = available("Dairy");
        cold.setStorageRequirement(StorageRequirement.REFRIGERATED);
        donationRepository.saveAndFlush(cold);

        ReservationConflictException e = conflictOf(() -> service.reserve(recipient.getId(), cold.getId()));

        assertThat(e.getReason()).isEqualTo(Reason.NOT_ELIGIBLE);
        assertThat(e.getMessage()).contains("refrigeration");
        assertThat(statusOf(cold.getId())).isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    void donationsBeyondTheTravelLimitAreRejected() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Organization organization = recipient.getOrganization();
        organization.setCoordinates(new BigDecimal("18.5"), new BigDecimal("73.8"));
        organization.setMatchingProfile(5, false, false, EnumSet.noneOf(FoodCategory.class));
        organizations.saveAndFlush(organization);
        FoodDonation far = available("Far");
        far.setPickupCoordinates(new BigDecimal("18.6"), new BigDecimal("73.8")); // about 11 km
        donationRepository.saveAndFlush(far);

        assertThat(conflictOf(() -> service.reserve(recipient.getId(), far.getId())).getReason())
                .isEqualTo(Reason.NOT_ELIGIBLE);
    }

    @Test
    void donationsFromDisabledDonorsAndMissingDonationsLookTheSame() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User disabled = saveUser(Role.DONOR);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        FoodDonation donation = saveDonation(disabled, DonationStatus.AVAILABLE);

        assertThatThrownBy(() -> service.reserve(recipient.getId(), donation.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.reserve(recipient.getId(), 999_999_999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void anOrganizationCannotHoldMoreThanTheLimitAndCanReserveAgainAfterReleasing() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        List<ReservationView> held = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) {
            held.add(service.reserve(recipient.getId(), available("Item " + i).getId()));
        }
        FoodDonation sixth = available("Sixth");

        assertThat(conflictOf(() -> service.reserve(recipient.getId(), sixth.getId())).getReason())
                .isEqualTo(Reason.LIMIT_REACHED);
        assertThat(statusOf(sixth.getId())).isEqualTo(DonationStatus.AVAILABLE);

        service.cancel(recipient.getId(), held.get(0).id(), null);
        assertThat(service.reserve(recipient.getId(), sixth.getId()).status()).isEqualTo(ReservationStatus.ACTIVE);
    }

    @Test
    void theClaimRefusesAStaleVersionAndAPassedDeadline() {
        FoodDonation donation = available("Stew");
        long version = donationRepository.findById(donation.getId()).orElseThrow().getVersion();

        assertThat(donationRepository.claimIfAvailable(donation.getId(), version + 7, Instant.now())).isZero();
        assertThat(donationRepository.claimIfAvailable(donation.getId(), version,
                Instant.now().plus(1, ChronoUnit.DAYS))).isZero();
        assertThat(donationRepository.claimIfAvailable(donation.getId(), version, Instant.now())).isEqualTo(1);
        assertThat(donationRepository.claimIfAvailable(donation.getId(), version + 1, Instant.now())).isZero();
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.RESERVED);
    }

    @Test
    void otherRolesCannotReserve() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        for (String role : new String[] {"DONOR", "VOLUNTEER", "ADMIN"}) {
            asRole(role, () -> assertThatThrownBy(() -> service.reserve(recipient.getId(), donation.getId()))
                    .as(role).isInstanceOf(AccessDeniedException.class));
        }
    }

    // ---------- release by the recipient ----------

    @Test
    void recipientReleasesAndTheDonationIsAvailableAgain() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());

        ReservationView closed = service.cancel(recipient.getId(), made.id(), "  Plans changed ");

        assertThat(closed.status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(closed.cancellable()).isFalse();
        assertThat(closed.addressVisible()).isFalse();
        assertThat(closed.pickupAddressLine()).isNull();
        DonationReservation saved = reservation(made.id());
        assertThat(saved.getClosedBy().getId()).isEqualTo(recipient.getId());
        assertThat(saved.getCloseReason()).isEqualTo("Plans changed");
        assertThat(saved.getClosedAt()).isNotNull();
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(matching.recommend(recipient.getId(), MatchCriteria.defaults()).getContent())
                .extracting(r -> r.donationId()).contains(donation.getId());
    }

    @Test
    void recipientsMayLeaveTheReasonEmpty() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());

        service.cancel(recipient.getId(), made.id(), null);

        assertThat(reservation(made.id()).getCloseReason()).isEqualTo("Released by the recipient");
    }

    @Test
    void releasingIsAuditedWithTheActor() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        service.cancel(recipient.getId(), made.id(), "No transport");
        auditLogs.flush();

        assertThat(auditLogs.findAll()).filteredOn(log -> log.getAction().equals("RESERVATION_CANCELLED")
                        && log.getEntityId().equals(made.id()))
                .singleElement().satisfies((AuditLog log) -> {
                    assertThat(log.getActor().getId()).isEqualTo(recipient.getId());
                    assertThat(log.getDetails()).contains("RECIPIENT", "RESERVED -> AVAILABLE");
                });
    }

    @Test
    void aColleagueMayReleaseButAnotherOrganizationMayNot() {
        User owner = saveRecipient(VerificationStatus.VERIFIED);
        User colleague = users.saveAndFlush(newColleague(owner.getOrganization()));
        User stranger = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(owner.getId(), available("Stew").getId());

        assertThatThrownBy(() -> service.cancel(stranger.getId(), made.id(), null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.get(stranger.getId(), made.id())).isInstanceOf(AccessDeniedException.class);
        assertThat(service.cancel(colleague.getId(), made.id(), null).status()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void volunteersAreNotPartiesToAReservation() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User volunteer = saveUser(Role.VOLUNTEER);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());

        assertThatThrownBy(() -> service.cancel(volunteer.getId(), made.id(), "x")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.get(volunteer.getId(), made.id())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void releasingAfterTheDeadlineExpiresTheDonationInsteadOfRepublishingIt() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());
        FoodDonation reserved = donationRepository.findById(donation.getId()).orElseThrow();
        reserved.setPickupDeadline(Instant.now().minus(5, ChronoUnit.MINUTES));
        donationRepository.saveAndFlush(reserved);

        service.cancel(recipient.getId(), made.id(), null);

        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.EXPIRED);
        assertThat(reservation(made.id()).getStatus()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void aClosedReservationCannotBeClosedByAnotherPersonButTheSamePersonCanRepeat() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User colleague = users.saveAndFlush(newColleague(recipient.getOrganization()));
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        service.cancel(recipient.getId(), made.id(), "first");

        assertThat(service.cancel(recipient.getId(), made.id(), "again").status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(conflictOf(() -> service.cancel(colleague.getId(), made.id(), "late")).getReason())
                .isEqualTo(Reason.ALREADY_CLOSED);
        assertThat(reservation(made.id()).getCloseReason()).isEqualTo("first");
    }

    @Test
    void releasingCancelsAPickupThatHasNotCollectedTheFoodYet() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());
        PickupAssignment pickup = assignments.saveAndFlush(
                new PickupAssignment(reservation(made.id()), TransportMode.VOLUNTEER, saveUser(Role.VOLUNTEER)));

        service.cancel(recipient.getId(), made.id(), null);

        PickupAssignment closed = assignments.findById(pickup.getId()).orElseThrow();
        assertThat(closed.getStatus()).isEqualTo(AssignmentStatus.CANCELLED);
        assertThat(closed.getClosedReason()).isEqualTo("The reservation was released");
        assertThat(closed.getClosedBy().getId()).isEqualTo(recipient.getId());
        assertThat(closed.getClosedAt()).isNotNull();
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.AVAILABLE);
        assertThat(auditLogs.findAll()).filteredOn(log -> log.getAction().equals("PICKUP_CANCELLED"))
                .extracting(AuditLog::getEntityId).contains(pickup.getId());
    }

    @Test
    void aPickupThatHasCollectedTheFoodBlocksRelease() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());
        PickupAssignment pickup = new PickupAssignment(reservation(made.id()), TransportMode.VOLUNTEER, saveUser(Role.VOLUNTEER));
        pickup.recordPickedUp(Instant.now());
        assignments.saveAndFlush(pickup);

        assertThat(conflictOf(() -> service.cancel(recipient.getId(), made.id(), null)).getReason())
                .isEqualTo(Reason.PICKUP_ARRANGED);
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.RESERVED);
        assertThat(reservation(made.id()).getStatus()).isEqualTo(ReservationStatus.ACTIVE);
        assertThat(assignments.findById(pickup.getId()).orElseThrow().getStatus()).isEqualTo(AssignmentStatus.PICKED_UP);
    }

    @Test
    void aFailedOrCancelledPickupDoesNotBlockRelease() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        PickupAssignment assignment = new PickupAssignment(reservation(made.id()), TransportMode.VOLUNTEER, saveUser(Role.VOLUNTEER));
        assignment.recordClosed(AssignmentStatus.CANCELLED, Instant.now(), "volunteer withdrew");
        assignments.saveAndFlush(assignment);

        assertThat(service.cancel(recipient.getId(), made.id(), null).status()).isEqualTo(ReservationStatus.CANCELLED);
    }

    @Test
    void aDonationThatHasMovedOnCannotBeReleased() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());
        FoodDonation moved = donationRepository.findById(donation.getId()).orElseThrow();
        moved.setStatus(DonationStatus.PICKED_UP);
        donationRepository.saveAndFlush(moved);

        assertThat(conflictOf(() -> service.cancel(recipient.getId(), made.id(), null)).getReason())
                .isEqualTo(Reason.NOT_RESERVED);
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.PICKED_UP);
    }

    @Test
    void overlongReasonIsRefused() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());

        assertThat(conflictOf(() -> service.cancel(recipient.getId(), made.id(), "x".repeat(501))).getReason())
                .isEqualTo(Reason.INVALID_REASON);
        assertThat(service.cancel(recipient.getId(), made.id(), "x".repeat(500)).status())
                .isEqualTo(ReservationStatus.CANCELLED);
    }

    // ---------- release by the donor or an admin ----------

    @Test
    void theDonorMayReleaseWithAReason() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());

        asRole("DONOR", () -> {
            assertThat(conflictOf(() -> service.cancel(donor.getId(), made.id(), "  ")).getReason())
                    .isEqualTo(Reason.INVALID_REASON);
            assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.RESERVED);

            ReservationView closed = service.cancel(donor.getId(), made.id(), "Oven broke, food spoiled");
            assertThat(closed.status()).isEqualTo(ReservationStatus.CANCELLED);
            assertThat(closed.addressVisible()).isTrue(); // the donor always knows their own address
        });

        DonationReservation saved = reservation(made.id());
        assertThat(saved.getClosedBy().getId()).isEqualTo(donor.getId());
        assertThat(saved.getCloseReason()).isEqualTo("Oven broke, food spoiled");
        assertThat(statusOf(donation.getId())).isEqualTo(DonationStatus.AVAILABLE);
    }

    @Test
    void anotherDonorCannotReleaseSomeoneElsesReservation() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        User otherDonor = saveUser(Role.DONOR);

        asRole("DONOR", () -> {
            assertThatThrownBy(() -> service.cancel(otherDonor.getId(), made.id(), "mine now"))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> service.get(otherDonor.getId(), made.id())).isInstanceOf(AccessDeniedException.class);
        });
        assertThat(reservation(made.id()).getStatus()).isEqualTo(ReservationStatus.ACTIVE);
    }

    @Test
    void anAdminMayReleaseWithAReason() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        User admin = saveUser(Role.ADMIN);

        asRole("ADMIN", () -> {
            assertThat(conflictOf(() -> service.cancel(admin.getId(), made.id(), null)).getReason())
                    .isEqualTo(Reason.INVALID_REASON);
            assertThat(service.cancel(admin.getId(), made.id(), "Reported unsafe").status())
                    .isEqualTo(ReservationStatus.CANCELLED);
        });
        assertThat(reservation(made.id()).getClosedBy().getId()).isEqualTo(admin.getId());
    }

    @Test
    void aReservedDonationCannotBeCancelledUntilTheReservationIsReleased() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView made = service.reserve(recipient.getId(), donation.getId());

        asRole("DONOR", () -> {
            assertThatThrownBy(() -> donationService.cancel(donor.getId(), donation.getId()))
                    .isInstanceOf(InvalidDonationStateException.class)
                    .hasMessageContaining("Release the reservation first");
            service.cancel(donor.getId(), made.id(), "Cannot hand it over");
            assertThat(donationService.cancel(donor.getId(), donation.getId()).status())
                    .isEqualTo(DonationStatus.CANCELLED);
        });
    }

    // ---------- history and queries ----------

    @Test
    void afterAReleaseAnotherOrganizationCanReserveAndBothAreKeptAsHistory() {
        User first = saveRecipient(VerificationStatus.VERIFIED);
        User second = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        ReservationView one = service.reserve(first.getId(), donation.getId());
        service.cancel(first.getId(), one.id(), "changed mind");
        ReservationView two = service.reserve(second.getId(), donation.getId());

        List<DonationReservation> history = reservations.findByDonationIdOrderByReservedAtAsc(donation.getId());

        assertThat(history).extracting(DonationReservation::getStatus)
                .containsExactly(ReservationStatus.CANCELLED, ReservationStatus.ACTIVE);
        assertThat(two.id()).isNotEqualTo(one.id());
        asRole("DONOR", () -> assertThat(service.historyForDonation(donor.getId(), donation.getId()))
                .extracting(ReservationView::id).containsExactly(one.id(), two.id()));
    }

    @Test
    void historyIsForTheOwnerOrAnAdminOnly() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        FoodDonation donation = available("Stew");
        service.reserve(recipient.getId(), donation.getId());
        User otherDonor = saveUser(Role.DONOR);
        User admin = saveUser(Role.ADMIN);

        asRole("DONOR", () -> assertThatThrownBy(() -> service.historyForDonation(otherDonor.getId(), donation.getId()))
                .isInstanceOf(AccessDeniedException.class));
        asRole("ADMIN", () -> assertThat(service.historyForDonation(admin.getId(), donation.getId())).hasSize(1));
        assertThatThrownBy(() -> service.historyForDonation(recipient.getId(), donation.getId()))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void recipientsListOnlyTheirOwnOrganizationsReservationsNewestFirst() {
        User mine = saveRecipient(VerificationStatus.VERIFIED);
        User other = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView a = service.reserve(mine.getId(), available("A").getId());
        ReservationView b = service.reserve(mine.getId(), available("B").getId());
        service.reserve(other.getId(), available("Theirs").getId());

        Page<ReservationView> page = service.listForRecipient(mine.getId(), 0, 10);

        assertThat(page.getContent()).extracting(ReservationView::id).containsExactly(b.id(), a.id());
        assertThat(service.activeCount(mine.getId())).isEqualTo(2);
        service.cancel(mine.getId(), a.id(), null);
        assertThat(service.activeCount(mine.getId())).isEqualTo(1);
    }

    @Test
    void donorViewsShowAddressAndRecipientContactButClosedRecipientViewsHideTheAddress() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        ReservationView made = service.reserve(recipient.getId(), available("Stew").getId());
        service.cancel(recipient.getId(), made.id(), null);

        ReservationView asRecipient = service.get(recipient.getId(), made.id());
        assertThat(asRecipient.pickupAddressLine()).isNull();
        assertThat(asRecipient.pickupCity()).isEqualTo("Pune");
        asRole("DONOR", () -> assertThat(service.get(donor.getId(), made.id()).pickupAddressLine())
                .isEqualTo("1 Test Street"));
    }

    @Test
    void unknownReservationIsNotFound() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        assertThatThrownBy(() -> service.get(recipient.getId(), 999_999_999L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancel(recipient.getId(), 999_999_999L, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
