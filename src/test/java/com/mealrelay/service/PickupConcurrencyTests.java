package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.HandoverCode;
import com.mealrelay.dto.PickupView;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.PickupConflictException.Reason;
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

/**
 * Many threads, each with its own database connection and transaction, against real PostgreSQL. These are NOT
 * rolled back: they really commit, to prove what the database allows. Every row they create is removed afterwards.
 * (Same approach and reasoning as {@link ReservationConcurrencyTests}.)
 */
@SpringBootTest
@ActiveProfiles("test")
class PickupConcurrencyTests {

    private static final int VOLUNTEERS = 10;

    @Autowired
    private PickupService pickups;
    @Autowired
    private ReservationService reservationService;
    @Autowired
    private UserRepository users;
    @Autowired
    private OrganizationRepository organizations;
    @Autowired
    private FoodDonationRepository donations;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder encoder;

    private final List<Long> userIds = new ArrayList<>();
    private final List<Long> organizationIds = new ArrayList<>();
    private final List<Long> donationIds = new ArrayList<>();
    private String passwordHash;

    @AfterEach
    void removeEverythingTheTestCreated() {
        String donationList = ids(donationIds);
        String userList = ids(userIds);
        String reservationSubquery = "(select id from donation_reservations where donation_id in (" + donationList + "))";
        String assignmentSubquery = "(select id from pickup_assignments where reservation_id in " + reservationSubquery + ")";
        if (!donationIds.isEmpty() || !userIds.isEmpty()) {
            jdbc.update("delete from notifications where donation_id in (" + donationList + ") or recipient_user_id in ("
                    + userList + ")");
        }
        if (!donationIds.isEmpty()) {
            jdbc.update("delete from handover_tokens where assignment_id in " + assignmentSubquery);
            jdbc.update("delete from delivery_confirmations where assignment_id in " + assignmentSubquery);
            jdbc.update("delete from pickup_assignments where reservation_id in " + reservationSubquery);
            jdbc.update("delete from donation_reservations where donation_id in (" + donationList + ")");
        }
        if (!userIds.isEmpty()) {
            jdbc.update("delete from audit_logs where actor_user_id in (" + userList + ")");
        }
        if (!donationIds.isEmpty()) {
            jdbc.update("delete from food_donations where id in (" + donationList + ")");
        }
        if (!userIds.isEmpty()) {
            jdbc.update("delete from users where id in (" + userList + ")");
        }
        if (!organizationIds.isEmpty()) {
            jdbc.update("delete from organizations where id in (" + ids(organizationIds) + ")");
        }
        SecurityContextHolder.clearContext();
    }

    private static String ids(List<Long> values) {
        return values.isEmpty() ? "0" : String.join(",", values.stream().map(String::valueOf).toList());
    }

    // ---------- data (each save commits on its own) ----------

    private User newUser(Role role, Organization organization) {
        if (passwordHash == null) {
            passwordHash = encoder.encode("not-a-real-password");
        }
        User user = new User("p" + UUID.randomUUID() + "@example.test", passwordHash, "Concurrent " + role, role);
        user.setOrganization(organization);
        user = users.saveAndFlush(user);
        userIds.add(user.getId());
        return user;
    }

    private User newVerifiedRecipient() {
        Organization organization = new Organization("Concurrent org " + UUID.randomUUID(),
                OrganizationType.RECIPIENT, "1 Main Street", "Pune");
        organization.markVerification(VerificationStatus.VERIFIED, null, Instant.now());
        organization = organizations.saveAndFlush(organization);
        organizationIds.add(organization.getId());
        return newUser(Role.RECIPIENT, organization);
    }

    private User newColleague(User recipient) {
        return newUser(Role.RECIPIENT, recipient.getOrganization());
    }

    /** A reserved donation held by the recipient. Returns the reservation id. */
    private Long newReservation(User donor, User recipient) {
        Instant now = Instant.now();
        FoodDonation donation = new FoodDonation(donor, "Concurrent " + UUID.randomUUID(), FoodCategory.COOKED_MEALS,
                new BigDecimal("5"), QuantityUnit.KILOGRAM, now.minus(1, ChronoUnit.HOURS), StorageRequirement.AMBIENT,
                "1 Test Street", "Pune", now.plus(3, ChronoUnit.HOURS));
        donation.setHandlingNotes("Safe");
        donation.setAllergenInfo("None");
        donation.setStatus(DonationStatus.AVAILABLE);
        donation = donations.saveAndFlush(donation);
        donationIds.add(donation.getId());
        Long donationId = donation.getId();
        ReservationView made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        return made.id();
    }

    // ---------- running tasks at the same moment ----------

    private record Task<T>(String role, Callable<T> call) {
    }

    private record Outcome<T>(T value, Throwable error) {
        boolean succeeded() {
            return error == null;
        }
    }

    /** Runs every task on its own thread, released together, each signed in with its own role. */
    private <T> List<Outcome<T>> race(List<Task<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome<T>>> futures = new ArrayList<>();
            for (Task<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + task.role()));
                    SecurityContextHolder.setContext(context);
                    try {
                        ready.countDown();
                        go.await();
                        return new Outcome<>(task.call().call(), null);
                    } catch (Throwable e) {
                        return new Outcome<T>(null, e);
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            ready.await(30, TimeUnit.SECONDS);
            go.countDown();
            List<Outcome<T>> results = new ArrayList<>();
            for (Future<Outcome<T>> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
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

    private long openAssignments(Long reservationId) {
        return count("select count(*) from pickup_assignments where reservation_id = ? and status in ('ASSIGNED','PICKED_UP')",
                reservationId);
    }

    private String donationStatusOf(Long reservationId) {
        return jdbc.queryForObject("select d.status from food_donations d join donation_reservations r on r.donation_id = d.id "
                + "where r.id = ?", String.class, reservationId);
    }

    private String reservationStatus(Long reservationId) {
        return jdbc.queryForObject("select status from donation_reservations where id = ?", String.class, reservationId);
    }

    private static void assertPickupReason(Throwable error, Reason... allowed) {
        assertThat(error).as("unexpected failure type: %s", error).isInstanceOf(PickupConflictException.class);
        assertThat(((PickupConflictException) error).getReason()).isIn((Object[]) allowed);
    }

    // ---------- the tests ----------

    @Test
    void whenManyVolunteersRaceForOnePickupExactlyOneWins() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        List<User> volunteers = new ArrayList<>();
        for (int i = 0; i < VOLUNTEERS; i++) {
            volunteers.add(newUser(Role.VOLUNTEER, null));
        }

        for (int round = 0; round < 3; round++) {
            Long reservationId = newReservation(donor, recipient);
            List<Task<PickupView>> tasks = volunteers.stream()
                    .map(v -> new Task<PickupView>("VOLUNTEER", () -> pickups.accept(v.getId(), reservationId))).toList();

            List<Outcome<PickupView>> results = race(tasks);

            assertThat(results.stream().filter(Outcome::succeeded)).as("winners in round %d", round).hasSize(1);
            results.stream().filter(o -> !o.succeeded()).forEach(o -> assertPickupReason(o.error(), Reason.ALREADY_TAKEN));
            assertThat(openAssignments(reservationId)).isEqualTo(1);
            assertThat(count("select count(*) from pickup_assignments where reservation_id = ?", reservationId)).isEqualTo(1);
            Long winner = results.stream().filter(Outcome::succeeded).findFirst().orElseThrow().value().id();
            assertThat(count("select count(*) from pickup_assignments where id = ? and volunteer_user_id in ("
                    + ids(volunteers.stream().map(User::getId).toList()) + ")", winner)).isEqualTo(1);
            assertThat(count("select count(*) from audit_logs where action = 'PICKUP_ASSIGNED' and entity_id = ?", winner))
                    .isEqualTo(1);
        }
    }

    @Test
    void aDoubleSubmitFromOneVolunteerIsHarmless() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        User volunteer = newUser(Role.VOLUNTEER, null);
        Long reservationId = newReservation(donor, recipient);

        List<Task<PickupView>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(new Task<>("VOLUNTEER", () -> pickups.accept(volunteer.getId(), reservationId)));
        }
        List<Outcome<PickupView>> results = race(tasks);

        results.forEach(o -> assertThat(o.error()).as("every double-click succeeds").isNull());
        assertThat(results.stream().map(o -> o.value().id()).distinct()).hasSize(1);
        assertThat(count("select count(*) from pickup_assignments where reservation_id = ?", reservationId)).isEqualTo(1);
        assertThat(count("select count(*) from audit_logs where action = 'PICKUP_ASSIGNED' and actor_user_id = ?",
                volunteer.getId())).isEqualTo(1);
    }

    @Test
    void theVolunteerLimitHoldsExactlyEvenWhenAcceptsArriveTogether() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        User volunteer = newUser(Role.VOLUNTEER, null);
        List<Long> reservationIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            reservationIds.add(newReservation(donor, recipient));
        }

        List<Task<PickupView>> tasks = reservationIds.stream()
                .map(id -> new Task<PickupView>("VOLUNTEER", () -> pickups.accept(volunteer.getId(), id))).toList();
        List<Outcome<PickupView>> results = race(tasks);

        assertThat(results.stream().filter(Outcome::succeeded)).hasSize(3);
        results.stream().filter(o -> !o.succeeded()).forEach(o -> assertPickupReason(o.error(), Reason.LIMIT_REACHED));
        assertThat(count("select count(*) from pickup_assignments where volunteer_user_id = ? and status = 'ASSIGNED'",
                volunteer.getId())).isEqualTo(3);
    }

    @Test
    void aVolunteerAndTheRecipientRacingForTheSamePickupGiveExactlyOneHolder() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();

        for (int round = 0; round < 5; round++) {
            // a fresh volunteer each round, so an earlier win can never trip the volunteer's own limit
            User volunteer = newUser(Role.VOLUNTEER, null);
            Long reservationId = newReservation(donor, recipient);
            List<Task<PickupView>> tasks = List.of(
                    new Task<>("VOLUNTEER", () -> pickups.accept(volunteer.getId(), reservationId)),
                    new Task<>("RECIPIENT", () -> pickups.arrangeSelfCollection(recipient.getId(), reservationId)));

            List<Outcome<PickupView>> results = race(tasks);

            assertThat(results.stream().filter(Outcome::succeeded)).as("round %d", round).hasSize(1);
            results.stream().filter(o -> !o.succeeded()).forEach(o -> assertPickupReason(o.error(), Reason.ALREADY_TAKEN));
            assertThat(openAssignments(reservationId)).isEqualTo(1);
        }
    }

    @Test
    void aHandoverCodeScannedTwiceAtOnceConfirmsOnlyOnce() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        User colleague = newColleague(recipient);
        User volunteer = newUser(Role.VOLUNTEER, null);

        for (int round = 0; round < 3; round++) {
            Long reservationId = newReservation(donor, recipient);
            PickupView accepted = TestRoles.as("VOLUNTEER", () -> pickups.accept(volunteer.getId(), reservationId));
            TestRoles.run("VOLUNTEER", () -> pickups.markPickedUp(volunteer.getId(), accepted.id()));
            HandoverCode code = TestRoles.as("VOLUNTEER",
                    () -> pickups.createHandoverCode(volunteer.getId(), accepted.id(), "https://app.test"));
            String token = QrTestSupport.tokenOf(code.link());

            List<Task<PickupView>> tasks = List.of(
                    new Task<>("RECIPIENT", () -> pickups.confirmHandover(recipient.getId(), token, new BigDecimal("5"), null)),
                    new Task<>("RECIPIENT", () -> pickups.confirmHandover(colleague.getId(), token, new BigDecimal("4"), null)),
                    new Task<>("RECIPIENT", () -> pickups.confirmHandover(recipient.getId(), token, new BigDecimal("3"), null)));
            List<Outcome<PickupView>> results = race(tasks);

            assertThat(results.stream().filter(Outcome::succeeded)).as("round %d", round).hasSize(1);
            results.stream().filter(o -> !o.succeeded())
                    .forEach(o -> assertPickupReason(o.error(), Reason.TOKEN_USED, Reason.INVALID_STATE));
            assertThat(count("select count(*) from delivery_confirmations where assignment_id = ?", accepted.id())).isEqualTo(1);
            assertThat(count("select count(*) from audit_logs where action = 'HANDOVER_CONFIRMED' and entity_id = ?",
                    accepted.id())).isEqualTo(1);
            assertThat(donationStatusOf(reservationId)).isEqualTo("COMPLETED");
            assertThat(reservationStatus(reservationId)).isEqualTo("FULFILLED");
        }
    }

    @Test
    void releasingTheReservationAndAcceptingAtTheSameTimeNeverLeavesAnOpenPickupOnAClosedReservation() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        User volunteer = newUser(Role.VOLUNTEER, null);

        for (int round = 0; round < 12; round++) {
            Long reservationId = newReservation(donor, recipient);
            List<Task<Object>> tasks = List.of(
                    new Task<>("VOLUNTEER", () -> pickups.accept(volunteer.getId(), reservationId)),
                    new Task<>("RECIPIENT", () -> reservationService.cancel(recipient.getId(), reservationId, "changed our mind")));

            List<Outcome<Object>> results = race(tasks);

            for (Outcome<Object> o : results) {
                if (!o.succeeded()) {
                    assertThat(o.error()).isInstanceOfAny(PickupConflictException.class, ReservationConflictException.class);
                }
            }
            // the release always wins in the end; an accepted pickup was cancelled along with it
            assertThat(reservationStatus(reservationId)).as("round %d", round).isEqualTo("CANCELLED");
            assertThat(donationStatusOf(reservationId)).isEqualTo("AVAILABLE");
            assertThat(openAssignments(reservationId)).as("no open pickup on a closed reservation").isZero();
        }
    }

    @Test
    void pickingUpAndReleasingAtTheSameTimeNeverMakesCollectedFoodAvailableAgain() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();

        int pickedUp = 0;
        int released = 0;
        for (int round = 0; round < 12; round++) {
            // a fresh volunteer each round: collected food stays "open" and would count against the limit
            User volunteer = newUser(Role.VOLUNTEER, null);
            Long reservationId = newReservation(donor, recipient);
            PickupView accepted = TestRoles.as("VOLUNTEER", () -> pickups.accept(volunteer.getId(), reservationId));
            List<Task<Object>> tasks = List.of(
                    new Task<>("VOLUNTEER", () -> pickups.markPickedUp(volunteer.getId(), accepted.id())),
                    new Task<>("RECIPIENT", () -> reservationService.cancel(recipient.getId(), reservationId, "changed our mind")));

            List<Outcome<Object>> results = race(tasks);

            String donation = donationStatusOf(reservationId);
            String reservation = reservationStatus(reservationId);
            String assignment = jdbc.queryForObject("select status from pickup_assignments where id = ?", String.class, accepted.id());
            boolean pickupWon = donation.equals("PICKED_UP");
            if (pickupWon) {
                pickedUp++;
                assertThat(reservation).as("round %d", round).isEqualTo("ACTIVE");
                assertThat(assignment).isEqualTo("PICKED_UP");
                assertThat(results.stream().filter(o -> !o.succeeded()).findFirst().orElseThrow().error())
                        .isInstanceOf(ReservationConflictException.class);
            } else {
                released++;
                assertThat(donation).as("round %d", round).isEqualTo("AVAILABLE");
                assertThat(reservation).isEqualTo("CANCELLED");
                assertThat(assignment).isEqualTo("CANCELLED");
                assertThat(results.stream().filter(o -> !o.succeeded()).findFirst().orElseThrow().error())
                        .isInstanceOf(PickupConflictException.class);
            }
        }
        assertThat(pickedUp + released).isEqualTo(12);
    }
}
