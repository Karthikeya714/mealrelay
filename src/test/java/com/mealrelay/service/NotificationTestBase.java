package com.mealrelay.service;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.MutableClock;
import com.mealrelay.TestClockConfig;
import com.mealrelay.TestRoles;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.repository.DonationReservationRepository;
import com.mealrelay.repository.NotificationRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.context.annotation.Import;

/** Shared set-up for the Phase 7 tests: a clock the test can move, and quick ways to reach a given situation. */
@Import(TestClockConfig.class)
abstract class NotificationTestBase extends IntegrationTestBase {

    @Autowired
    protected MutableClock clock;
    @Autowired
    protected ReservationService reservationService;
    @Autowired
    protected PickupService pickupService;
    @Autowired
    protected NotificationRepository notificationRepository;
    @Autowired
    protected DonationReservationRepository reservations;
    @Autowired
    protected PickupAssignmentRepository assignmentRepository;
    @PersistenceContext
    protected EntityManager entityManager;

    protected User donor;

    /** A reserved donation: who holds it, which donation, which reservation. */
    protected record Reserved(User recipient, Long donationId, Long reservationId) {
    }

    @BeforeEach
    void resetClock() {
        clock.set(Instant.now());
    }

    protected Reserved reservedBy(User recipient) {
        if (donor == null) {
            donor = saveUser(Role.DONOR);
        }
        FoodDonation donation = saveDonation(donor, DonationStatus.AVAILABLE);
        Long donationId = donation.getId();
        ReservationView made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        return new Reserved(recipient, donationId, made.id());
    }

    protected Reserved reserved() {
        return reservedBy(saveRecipient(VerificationStatus.VERIFIED));
    }

    protected User volunteer() {
        return saveUser(Role.VOLUNTEER);
    }

    protected Long accept(User volunteer, Reserved r) {
        return TestRoles.as("VOLUNTEER", () -> pickupService.accept(volunteer.getId(), r.reservationId())).id();
    }

    /** A second user of the recipient's organization. */
    protected User colleagueOf(User recipient) {
        User colleague = new User(uniqueEmail("colleague"), passwordEncoder.encode(PASSWORD), "Colleague", Role.RECIPIENT);
        colleague.markEmailVerified(java.time.Instant.now());
        colleague.setOrganization(recipient.getOrganization());
        return users.saveAndFlush(colleague);
    }

    protected List<Notification> notificationsOf(User user) {
        notificationRepository.flush();
        entityManager.clear();
        return notificationRepository.findByRecipientId(user.getId(), PageRequest.of(0, 100)).getContent();
    }

    protected List<Notification> notificationsOf(User user, NotificationType type) {
        return notificationsOf(user).stream().filter(n -> n.getType() == type).toList();
    }

    protected DonationStatus donationStatus(Long donationId) {
        donationRepository.flush();
        entityManager.clear();
        return donationRepository.findById(donationId).orElseThrow().getStatus();
    }

    protected DonationReservation reservation(Long id) {
        reservations.flush();
        entityManager.clear();
        return reservations.findById(id).orElseThrow();
    }

    protected ReservationStatus reservationStatus(Long id) {
        return reservation(id).getStatus();
    }

    protected List<String> auditActions() {
        auditLogs.flush();
        return auditLogs.findAll().stream().map(a -> a.getAction()).toList();
    }

    /** Moves the donation's pickup deadline (it must stay after the preparation time). */
    protected void setDeadline(Long donationId, Instant deadline) {
        FoodDonation donation = donationRepository.findById(donationId).orElseThrow();
        donation.setPickupDeadline(deadline);
        donationRepository.saveAndFlush(donation);
    }
}
