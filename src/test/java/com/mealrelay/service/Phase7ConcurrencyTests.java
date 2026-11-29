package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.NotificationRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.service.notification.NotificationDispatcher;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Background work run by several threads at once, each with its own database connection and transaction, as it would
 * be on two servers. These tests really commit (they are not rolled back) and delete what they create afterwards.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(NotificationDispatchTests.FakeChannelConfig.class)
class Phase7ConcurrencyTests {

    @Autowired
    private ExpiryService expiry;
    @Autowired
    private NotificationDispatcher dispatcher;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private PickupService pickupService;
    @Autowired
    private UserRepository users;
    @Autowired
    private OrganizationRepository organizations;
    @Autowired
    private FoodDonationRepository donations;
    @Autowired
    private NotificationRepository notifications;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private FakeChannel channel;
    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder encoder;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> organizationIds = new ArrayList<>();
    private final List<Long> donationIds = new ArrayList<>();
    private String passwordHash;

    @BeforeEach
    void quietChannel() {
        channel.reset();
    }

    @AfterEach
    void removeEverythingTheTestCreated() {
        String donationList = ids(donationIds);
        String userList = ids(userIds);
        String reservationSubquery = "(select id from donation_reservations where donation_id in (" + donationList + "))";
        jdbc.update("delete from notifications where donation_id in (" + donationList + ") or recipient_user_id in (" + userList + ")");
        jdbc.update("delete from audit_logs where actor_user_id in (" + userList + ") or (entity_type = 'FoodDonation' and entity_id in ("
                + donationList + ")) or (entity_type = 'DonationReservation' and entity_id in " + reservationSubquery + ")");
        jdbc.update("delete from pickup_assignments where reservation_id in " + reservationSubquery);
        jdbc.update("delete from donation_reservations where donation_id in (" + donationList + ")");
        jdbc.update("delete from food_donations where id in (" + donationList + ")");
        jdbc.update("delete from users where id in (" + userList + ")");
        jdbc.update("delete from organizations where id in (" + ids(organizationIds) + ")");
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    private static String ids(List<Long> values) {
        return values.isEmpty() ? "0" : String.join(",", values.stream().map(String::valueOf).toList());
    }

    // ---------- data ----------

    private User newUser(Role role, Organization organization) {
        if (passwordHash == null) {
            passwordHash = encoder.encode("not-a-real-password");
        }
        User user = new User("p7" + UUID.randomUUID() + "@example.test", passwordHash, "Concurrent " + role, role);
        user.setOrganization(organization);
        user = users.saveAndFlush(user);
        userIds.add(user.getId());
        return user;
    }

    private User newRecipient() {
        Organization organization = new Organization("Concurrent org " + UUID.randomUUID(), OrganizationType.RECIPIENT,
                "1 Main Street", "Pune");
        organization.markVerification(VerificationStatus.VERIFIED, null, Instant.now());
        organization = organizations.saveAndFlush(organization);
        organizationIds.add(organization.getId());
        return newUser(Role.RECIPIENT, organization);
    }

    private FoodDonation newDonation(User donor, DonationStatus status, Instant deadline) {
        Instant now = Instant.now();
        FoodDonation donation = new FoodDonation(donor, "Concurrent " + UUID.randomUUID(), FoodCategory.COOKED_MEALS,
                new BigDecimal("5"), QuantityUnit.KILOGRAM, now.minus(6, ChronoUnit.HOURS), StorageRequirement.AMBIENT,
                "1 Test Street", "Pune", deadline);
        donation.setHandlingNotes("Safe");
        donation.setAllergenInfo("None");
        donation.setStatus(status);
        donation = donations.saveAndFlush(donation);
        donationIds.add(donation.getId());
        return donation;
    }

    private FoodDonation overdueAvailable(User donor) {
        return newDonation(donor, DonationStatus.AVAILABLE, Instant.now().minus(1, ChronoUnit.HOURS));
    }

    /** A reserved donation whose deadline has just passed (the reservation was made while it was still open). */
    private Long overdueReserved(User donor, User recipient) {
        FoodDonation donation = newDonation(donor, DonationStatus.AVAILABLE, Instant.now().plus(2, ChronoUnit.HOURS));
        Long donationId = donation.getId();
        ReservationView made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        jdbc.update("update food_donations set pickup_deadline = now() - interval '1 minute' where id = ?", donationId);
        return made.id();
    }

    private record Task<T>(String role, Callable<T> call) {
    }

    private record Outcome<T>(T value, Throwable error) {
        boolean succeeded() {
            return error == null;
        }
    }

    private <T> List<Outcome<T>> race(List<Task<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome<T>>> futures = new ArrayList<>();
            for (Task<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    TestRoles.as(task.role(), () -> null); // no-op: the role is applied below through the context
                    var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new org.springframework.security.authentication.TestingAuthenticationToken(
                            "x", "x", "ROLE_" + task.role()));
                    org.springframework.security.core.context.SecurityContextHolder.setContext(context);
                    try {
                        ready.countDown();
                        go.await();
                        return new Outcome<>(task.call().call(), null);
                    } catch (Throwable e) {
                        return new Outcome<T>(null, e);
                    } finally {
                        org.springframework.security.core.context.SecurityContextHolder.clearContext();
                    }
                }));
            }
            ready.await(30, TimeUnit.SECONDS);
            go.countDown();
            List<Outcome<T>> results = new ArrayList<>();
            for (Future<Outcome<T>> future : futures) {
                results.add(future.get(90, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    // ---------- expiry ----------

    @Test
    void severalExpiryRunsAtOnceExpireEveryDonationExactlyOnce() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newRecipient();
        User otherRecipient = newRecipient(); // one organization may hold at most 5 reservations
        User volunteer = newUser(Role.VOLUNTEER, null);
        List<Long> expectedDonations = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            expectedDonations.add(overdueAvailable(donor).getId());
        }
        List<Long> reservationIds = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Long reservationId = overdueReserved(donor, i < 3 ? recipient : otherRecipient);
            reservationIds.add(reservationId);
            expectedDonations.add(jdbc.queryForObject("select donation_id from donation_reservations where id = ?", Long.class, reservationId));
        }
        // three of the reserved ones also have a volunteer who has not collected yet (accepted before the deadline passed)
        // -> accept needs the deadline in the future, so give them back a moment of time first
        for (int i = 0; i < 3; i++) {
            Long reservationId = reservationIds.get(i);
            jdbc.update("update food_donations set pickup_deadline = now() + interval '1 hour' where id = "
                    + "(select donation_id from donation_reservations where id = ?)", reservationId);
            TestRoles.as("VOLUNTEER", () -> pickupService.accept(volunteer.getId(), reservationId));
            jdbc.update("update food_donations set pickup_deadline = now() - interval '1 minute' where id = "
                    + "(select donation_id from donation_reservations where id = ?)", reservationId);
        }

        List<Outcome<Integer>> results = race(List.of(
                new Task<>("ADMIN", expiry::expireOverdue),
                new Task<>("ADMIN", expiry::expireOverdue),
                new Task<>("ADMIN", expiry::expireOverdue)));

        results.forEach(o -> assertThat(o.error()).isNull());
        int total = results.stream().mapToInt(Outcome::value).sum();
        assertThat(total).as("every donation expired by exactly one of the runs").isEqualTo(12);
        for (Long donationId : expectedDonations) {
            assertThat(jdbc.queryForObject("select status from food_donations where id = ?", String.class, donationId))
                    .isEqualTo("EXPIRED");
            assertThat(count("select count(*) from audit_logs where action = 'DONATION_EXPIRED' and entity_id = ?", donationId))
                    .as("one audit entry for donation %d", donationId).isEqualTo(1);
            assertThat(count("select count(*) from notifications where type = 'DONATION_EXPIRED' and donation_id = ?", donationId))
                    .as("notifications for donation %d (donor, plus the organization for reserved ones)", donationId)
                    .isBetween(1L, 3L);
        }
        for (Long reservationId : reservationIds) {
            assertThat(jdbc.queryForObject("select status from donation_reservations where id = ?", String.class, reservationId))
                    .isEqualTo("EXPIRED");
        }
        assertThat(count("select count(*) from pickup_assignments where status = 'CANCELLED' and reservation_id in ("
                + ids(reservationIds) + ")")).isEqualTo(3);
        assertThat(count("select count(*) from pickup_assignments where status in ('ASSIGNED','PICKED_UP') and reservation_id in ("
                + ids(reservationIds) + ")")).isZero();
        assertThat(count("select count(*) from notifications where type = 'DONATION_EXPIRED' and recipient_user_id = ?", donor.getId()))
                .as("the donor hears about each donation once").isEqualTo(12);
    }

    @Test
    void foodThatWasPickedUpIsNeverExpiredEvenWhenManyRunsRaceOverIt() throws Exception {
        User donor = newUser(Role.DONOR, null);
        FoodDonation onTheRoad = newDonation(donor, DonationStatus.PICKED_UP, Instant.now().minus(1, ChronoUnit.HOURS));
        FoodDonation done = newDonation(donor, DonationStatus.COMPLETED, Instant.now().minus(1, ChronoUnit.HOURS));

        List<Outcome<Integer>> results = race(List.of(
                new Task<>("ADMIN", expiry::expireOverdue), new Task<>("ADMIN", expiry::expireOverdue)));

        results.forEach(o -> assertThat(o.error()).isNull());
        assertThat(results.stream().mapToInt(Outcome::value).sum()).isZero();
        assertThat(jdbc.queryForObject("select status from food_donations where id = ?", String.class, onTheRoad.getId()))
                .isEqualTo("PICKED_UP");
        assertThat(jdbc.queryForObject("select status from food_donations where id = ?", String.class, done.getId()))
                .isEqualTo("COMPLETED");
    }

    @Test
    void expiryAndAReleaseRacingLeaveOneConsistentOutcome() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newRecipient();

        for (int round = 0; round < 10; round++) {
            Long reservationId = overdueReserved(donor, recipient);
            Long donationId = jdbc.queryForObject("select donation_id from donation_reservations where id = ?", Long.class, reservationId);

            List<Outcome<Object>> results = race(List.of(
                    new Task<>("ADMIN", () -> expiry.expireOverdue()),
                    new Task<>("RECIPIENT", () -> reservationService.cancel(recipient.getId(), reservationId, "too late"))));

            for (Outcome<Object> o : results) {
                if (!o.succeeded()) {
                    assertThat(o.error()).isInstanceOf(ReservationConflictException.class);
                }
            }
            assertThat(jdbc.queryForObject("select status from food_donations where id = ?", String.class, donationId))
                    .as("round %d", round).isEqualTo("EXPIRED");
            assertThat(jdbc.queryForObject("select status from donation_reservations where id = ?", String.class, reservationId))
                    .isIn("CANCELLED", "EXPIRED");
            assertThat(count("select count(*) from donation_reservations where donation_id = ? and status = 'ACTIVE'", donationId)).isZero();
        }
    }

    // ---------- delivery ----------

    @Test
    void dispatchersRunningTogetherDeliverEachNotificationExactlyOnce() throws Exception {
        User user = newUser(Role.DONOR, null);
        List<Long> created = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            Notification n = notifications.saveAndFlush(
                    new Notification(user, NotificationType.PICKUP_ASSIGNED, "Concurrent " + i, "m"));
            created.add(n.getId());
        }
        channel.slowDown(15); // widen the window in which two dispatchers could collide

        List<Outcome<NotificationDispatcher.Result>> results = race(List.of(
                new Task<>("ADMIN", dispatcher::dispatchDue), new Task<>("ADMIN", dispatcher::dispatchDue),
                new Task<>("ADMIN", dispatcher::dispatchDue)));

        results.forEach(o -> assertThat(o.error()).isNull());
        for (Long id : created) {
            assertThat(channel.callsFor(id)).as("channel calls for notification %d", id).isEqualTo(1);
            assertThat(jdbc.queryForObject("select status from notifications where id = ?", String.class, id)).isEqualTo("DELIVERED");
            assertThat(count("select delivery_attempts from notifications where id = ?", id)).isEqualTo(1);
        }
        assertThat(results.stream().mapToInt(o -> o.value().delivered()).sum()).isEqualTo(30);
    }
}
