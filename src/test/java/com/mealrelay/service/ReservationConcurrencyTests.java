package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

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
import com.mealrelay.exception.ReservationConflictException;
import com.mealrelay.exception.ReservationConflictException.Reason;
import com.mealrelay.dto.ReservationView;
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
 * Many threads, each with its own database connection and transaction, against real PostgreSQL. Unlike the
 * other tests these are NOT rolled back: they must really commit to prove what the database allows. Every
 * row they create is removed afterwards.
 *
 * <p>The plan allows "Testcontainers or an equivalent setup"; this uses the disposable PostgreSQL that
 * all tests use (see README), because no container engine is available on the development machine.
 */
@SpringBootTest
@ActiveProfiles("test")
class ReservationConcurrencyTests {

    private static final int RECIPIENTS = 10;

    @Autowired
    private ReservationService service;
    @Autowired
    private DonationService donationService;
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
        String organizationList = ids(organizationIds);
        if (!donationIds.isEmpty() || !userIds.isEmpty()) {
            jdbc.update("delete from notifications where donation_id in (" + donationList + ") or recipient_user_id in ("
                    + userList + ")");
        }
        if (!donationIds.isEmpty()) {
            jdbc.update("delete from pickup_assignments where reservation_id in "
                    + "(select id from donation_reservations where donation_id in (" + donationList + "))");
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
            jdbc.update("delete from organizations where id in (" + organizationList + ")");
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
        User user = new User("c" + UUID.randomUUID() + "@example.test", passwordHash, "Concurrent " + role, role);
        user.setOrganization(organization);
        user = users.saveAndFlush(user);
        userIds.add(user.getId());
        return user;
    }

    private Organization newVerifiedOrganization() {
        Organization organization = new Organization("Concurrent org " + UUID.randomUUID(),
                OrganizationType.RECIPIENT, "1 Main Street", "Pune");
        organization.markVerification(VerificationStatus.VERIFIED, null, Instant.now());
        organization = organizations.saveAndFlush(organization);
        organizationIds.add(organization.getId());
        return organization;
    }

    private User newVerifiedRecipient() {
        return newUser(Role.RECIPIENT, newVerifiedOrganization());
    }

    private FoodDonation newAvailableDonation(User donor) {
        Instant now = Instant.now();
        FoodDonation donation = new FoodDonation(donor, "Concurrent " + UUID.randomUUID(), FoodCategory.COOKED_MEALS,
                new BigDecimal("5"), QuantityUnit.KILOGRAM, now.minus(1, ChronoUnit.HOURS), StorageRequirement.AMBIENT,
                "1 Test Street", "Pune", now.plus(3, ChronoUnit.HOURS));
        donation.setHandlingNotes("Safe");
        donation.setAllergenInfo("None");
        donation.setStatus(DonationStatus.AVAILABLE);
        donation = donations.saveAndFlush(donation);
        donationIds.add(donation.getId());
        return donation;
    }

    // ---------- running tasks at the same moment ----------

    /** The result of one concurrent call: a value or the exception it threw. */
    private record Outcome<T>(T value, Throwable error) {
        boolean succeeded() {
            return error == null;
        }
    }

    /** Runs every task on its own thread, released together, each signed in with the given role. */
    private <T> List<Outcome<T>> race(String role, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            CountDownLatch ready = new CountDownLatch(tasks.size());
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Outcome<T>>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    SecurityContext context = SecurityContextHolder.createEmptyContext();
                    context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + role));
                    SecurityContextHolder.setContext(context);
                    try {
                        ready.countDown();
                        go.await();
                        return new Outcome<>(task.call(), null);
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

    private long activeReservations(Long donationId) {
        return count("select count(*) from donation_reservations where donation_id = ? and status = 'ACTIVE'", donationId);
    }

    private String donationStatus(Long donationId) {
        return jdbc.queryForObject("select status from food_donations where id = ?", String.class, donationId);
    }

    private static void assertReason(Throwable error, Reason... allowed) {
        assertThat(error).as("unexpected failure type: %s", error).isInstanceOf(ReservationConflictException.class);
        assertThat(((ReservationConflictException) error).getReason()).isIn((Object[]) allowed);
    }

    // ---------- the tests ----------

    @Test
    void whenManyOrganizationsRaceForOneDonationExactlyOneWins() throws Exception {
        User donor = newUser(Role.DONOR, null);
        List<User> recipients = new ArrayList<>();
        for (int i = 0; i < RECIPIENTS; i++) {
            recipients.add(newVerifiedRecipient());
        }

        for (int round = 0; round < 3; round++) {
            FoodDonation donation = newAvailableDonation(donor);
            List<Callable<ReservationView>> tasks = recipients.stream()
                    .<Callable<ReservationView>>map(r -> () -> service.reserve(r.getId(), donation.getId())).toList();

            List<Outcome<ReservationView>> results = race("RECIPIENT", tasks);

            assertThat(results.stream().filter(Outcome::succeeded)).as("winners in round %d", round).hasSize(1);
            results.stream().filter(o -> !o.succeeded()).forEach(o -> assertReason(o.error(), Reason.ALREADY_RESERVED));
            assertThat(activeReservations(donation.getId())).isEqualTo(1);
            assertThat(count("select count(*) from donation_reservations where donation_id = ?", donation.getId()))
                    .isEqualTo(1);
            assertThat(donationStatus(donation.getId())).isEqualTo("RESERVED");
            assertThat(count("select count(*) from audit_logs where action = 'RESERVATION_CREATED' and entity_id = ?",
                    results.stream().filter(Outcome::succeeded).findFirst().orElseThrow().value().id())).isEqualTo(1);
        }
    }

    @Test
    void theWinnerIsTheOneRecordedInTheDatabase() throws Exception {
        User donor = newUser(Role.DONOR, null);
        List<User> recipients = new ArrayList<>();
        for (int i = 0; i < RECIPIENTS; i++) {
            recipients.add(newVerifiedRecipient());
        }
        FoodDonation donation = newAvailableDonation(donor);
        List<Callable<ReservationView>> tasks = recipients.stream()
                .<Callable<ReservationView>>map(r -> () -> service.reserve(r.getId(), donation.getId())).toList();

        List<Outcome<ReservationView>> results = race("RECIPIENT", tasks);

        int winnerIndex = -1;
        for (int i = 0; i < results.size(); i++) {
            if (results.get(i).succeeded()) {
                winnerIndex = i;
            }
        }
        Long reservedBy = jdbc.queryForObject("select reserved_by_user_id from donation_reservations where donation_id = ?",
                Long.class, donation.getId());
        assertThat(winnerIndex).isNotNegative();
        assertThat(reservedBy).isEqualTo(recipients.get(winnerIndex).getId());
    }

    @Test
    void aDoubleSubmitFromTheSameOrganizationCreatesOneReservationAndEveryCallSucceeds() throws Exception {
        User donor = newUser(Role.DONOR, null);
        Organization organization = newVerifiedOrganization();
        User recipient = newUser(Role.RECIPIENT, organization);
        FoodDonation donation = newAvailableDonation(donor);
        List<Callable<ReservationView>> tasks = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            tasks.add(() -> service.reserve(recipient.getId(), donation.getId()));
        }

        List<Outcome<ReservationView>> results = race("RECIPIENT", tasks);

        results.forEach(o -> assertThat(o.error()).as("every repeated submit is answered safely").isNull());
        assertThat(results.stream().map(o -> o.value().id()).distinct()).hasSize(1);
        assertThat(count("select count(*) from donation_reservations where donation_id = ?", donation.getId())).isEqualTo(1);
        assertThat(count("select count(*) from audit_logs where action = 'RESERVATION_CREATED' and entity_id = ?",
                results.get(0).value().id())).isEqualTo(1);
    }

    @Test
    void anOrganizationCannotBeatItsLimitByReservingManyDonationsAtOnce() throws Exception {
        User donor = newUser(Role.DONOR, null);
        Organization organization = newVerifiedOrganization();
        List<User> colleagues = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            colleagues.add(newUser(Role.RECIPIENT, organization));
        }
        List<FoodDonation> twelve = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            twelve.add(newAvailableDonation(donor));
        }
        List<Callable<ReservationView>> tasks = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            User actor = colleagues.get(i);
            FoodDonation donation = twelve.get(i);
            tasks.add(() -> service.reserve(actor.getId(), donation.getId()));
        }

        List<Outcome<ReservationView>> results = race("RECIPIENT", tasks);

        assertThat(results.stream().filter(Outcome::succeeded)).hasSize(5);
        results.stream().filter(o -> !o.succeeded()).forEach(o -> assertReason(o.error(), Reason.LIMIT_REACHED));
        assertThat(count("select count(*) from donation_reservations where recipient_organization_id = ? and status = 'ACTIVE'",
                organization.getId())).isEqualTo(5);
        assertThat(count("select count(*) from food_donations where id in (" + ids(donationIds)
                + ") and status = 'RESERVED'")).isEqualTo(5);
    }

    @Test
    void reservingRacingAgainstTheDonorCancellingNeverLeavesAnInconsistentState() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();
        int reserved = 0;
        int cancelled = 0;

        for (int round = 0; round < 12; round++) {
            FoodDonation donation = newAvailableDonation(donor);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Outcome<Object>> reserve = pool.submit(() -> asRole("RECIPIENT", go,
                    () -> service.reserve(recipient.getId(), donation.getId())));
            Future<Outcome<Object>> cancel = pool.submit(() -> asRole("DONOR", go,
                    () -> donationService.cancel(donor.getId(), donation.getId())));
            go.countDown();
            Outcome<Object> reserveResult = reserve.get(60, TimeUnit.SECONDS);
            Outcome<Object> cancelResult = cancel.get(60, TimeUnit.SECONDS);
            pool.shutdownNow();

            assertThat(reserveResult.succeeded() && cancelResult.succeeded())
                    .as("a donation cannot be both reserved and cancelled (round %d)", round).isFalse();
            String status = donationStatus(donation.getId());
            if (reserveResult.succeeded()) {
                reserved++;
                assertThat(status).isEqualTo("RESERVED");
                assertThat(activeReservations(donation.getId())).isEqualTo(1);
            } else {
                assertThat(reserveResult.error()).isInstanceOf(ReservationConflictException.class);
                assertThat(activeReservations(donation.getId())).isZero();
            }
            if (cancelResult.succeeded()) {
                cancelled++;
                assertThat(status).isEqualTo("CANCELLED");
            }
            if (!reserveResult.succeeded() && !cancelResult.succeeded()) {
                org.junit.jupiter.api.Assertions.fail("neither action succeeded: " + reserveResult.error() + " / " + cancelResult.error());
            }
        }
        assertThat(reserved + cancelled).isEqualTo(12);
    }

    @Test
    void twoPeopleReleasingTheSameReservationAtOnceCloseItOnce() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User recipient = newVerifiedRecipient();

        for (int round = 0; round < 5; round++) {
            FoodDonation donation = newAvailableDonation(donor);
            asRoleNow("RECIPIENT");
            ReservationView made = service.reserve(recipient.getId(), donation.getId());
            SecurityContextHolder.clearContext();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Outcome<Object>> byRecipient = pool.submit(() -> asRole("RECIPIENT", go,
                    () -> service.cancel(recipient.getId(), made.id(), "recipient")));
            Future<Outcome<Object>> byDonor = pool.submit(() -> asRole("DONOR", go,
                    () -> service.cancel(donor.getId(), made.id(), "donor")));
            go.countDown();
            Outcome<Object> first = byRecipient.get(60, TimeUnit.SECONDS);
            Outcome<Object> second = byDonor.get(60, TimeUnit.SECONDS);
            pool.shutdownNow();

            assertThat(first.succeeded() ^ second.succeeded()).as("exactly one release wins (round %d)", round).isTrue();
            assertReason(first.succeeded() ? second.error() : first.error(), Reason.ALREADY_CLOSED);
            assertThat(count("select count(*) from audit_logs where action = 'RESERVATION_CANCELLED' and entity_id = ?",
                    made.id())).isEqualTo(1);
            assertThat(donationStatus(donation.getId())).isEqualTo("AVAILABLE");
            assertThat(activeReservations(donation.getId())).isZero();
        }
    }

    @Test
    void aReleaseRacingAFreshReservationKeepsAtMostOneActiveReservation() throws Exception {
        User donor = newUser(Role.DONOR, null);
        User holder = newVerifiedRecipient();
        User challenger = newVerifiedRecipient();

        for (int round = 0; round < 8; round++) {
            FoodDonation donation = newAvailableDonation(donor);
            asRoleNow("RECIPIENT");
            ReservationView held = service.reserve(holder.getId(), donation.getId());
            SecurityContextHolder.clearContext();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch go = new CountDownLatch(1);
            Future<Outcome<Object>> release = pool.submit(() -> asRole("DONOR", go,
                    () -> service.cancel(donor.getId(), held.id(), "changed")));
            Future<Outcome<Object>> reserve = pool.submit(() -> asRole("RECIPIENT", go,
                    () -> service.reserve(challenger.getId(), donation.getId())));
            go.countDown();
            Outcome<Object> releaseResult = release.get(60, TimeUnit.SECONDS);
            Outcome<Object> reserveResult = reserve.get(60, TimeUnit.SECONDS);
            pool.shutdownNow();

            assertThat(releaseResult.error()).as("the donor's release always works").isNull();
            long active = activeReservations(donation.getId());
            assertThat(active).isLessThanOrEqualTo(1);
            if (reserveResult.succeeded()) {
                assertThat(active).isEqualTo(1);
                assertThat(donationStatus(donation.getId())).isEqualTo("RESERVED");
            } else {
                assertReason(reserveResult.error(), Reason.ALREADY_RESERVED, Reason.CHANGED);
                assertThat(active).isZero();
                assertThat(donationStatus(donation.getId())).isEqualTo("AVAILABLE");
            }
        }
    }

    // ---------- small helpers for two-thread races ----------

    private static void asRoleNow(String role) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new TestingAuthenticationToken("x", "x", "ROLE_" + role));
        SecurityContextHolder.setContext(context);
    }

    private static Outcome<Object> asRole(String role, CountDownLatch go, Callable<Object> task) {
        asRoleNow(role);
        try {
            go.await();
            return new Outcome<>(task.call(), null);
        } catch (Throwable e) {
            return new Outcome<>(null, e);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
