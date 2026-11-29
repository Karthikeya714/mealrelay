package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.mealrelay.entity.DonationReservation;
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
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Runs against the real PostgreSQL configured in the test profile (no in-memory replacement).
 * Every test runs in a transaction that is rolled back, so tests do not leave data behind.
 * Helper methods build valid objects; tests then break exactly one rule at a time.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
abstract class PersistenceTestBase {

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Autowired
    protected TestEntityManager em;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected UserRepository users;
    @Autowired
    protected OrganizationRepository organizations;
    @Autowired
    protected FoodDonationRepository donations;
    @Autowired
    protected DonationReservationRepository reservations;
    @Autowired
    protected PickupAssignmentRepository assignments;
    @Autowired
    protected DeliveryConfirmationRepository deliveries;
    @Autowired
    protected NotificationRepository notifications;
    @Autowired
    protected AuditLogRepository auditLogs;

    protected static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS);
    }

    protected User savedUser(Role role) {
        int n = COUNTER.incrementAndGet();
        // "hash-placeholder" is not a real credential; Phase 2 stores BCrypt hashes here.
        return users.saveAndFlush(new User("user" + n + "@example.test", "hash-placeholder", "User " + n, role));
    }

    protected Organization savedOrganization(OrganizationType type) {
        int n = COUNTER.incrementAndGet();
        return organizations.saveAndFlush(new Organization("Org " + n, type, "1 Main Street", "Pune"));
    }

    protected User savedRecipientUser(Organization organization) {
        User recipient = new User("recipient" + COUNTER.incrementAndGet() + "@example.test",
                "hash-placeholder", "Recipient", Role.RECIPIENT);
        recipient.setOrganization(organization);
        return users.saveAndFlush(recipient);
    }

    protected Organization savedVerifiedRecipientOrganization(User admin) {
        Organization organization = savedOrganization(OrganizationType.RECIPIENT);
        organization.markVerification(VerificationStatus.VERIFIED, admin, now());
        return organizations.saveAndFlush(organization);
    }

    protected FoodDonation newDonation(User donor) {
        return new FoodDonation(donor, "Vegetable curry", FoodCategory.COOKED_MEALS,
                new BigDecimal("12.500"), QuantityUnit.KILOGRAM, now().minus(1, ChronoUnit.HOURS),
                StorageRequirement.HOT_HELD, "5 Market Road", "Pune", now().plus(3, ChronoUnit.HOURS));
    }

    protected FoodDonation savedDonation(User donor) {
        return donations.saveAndFlush(newDonation(donor));
    }

    protected FoodDonation savedAvailableDonation(User donor) {
        FoodDonation donation = newDonation(donor);
        donation.setStatus(DonationStatus.AVAILABLE);
        return donations.saveAndFlush(donation);
    }

    /** Creates a donation plus a reservation by a verified recipient organization. */
    protected DonationReservation savedReservation(FoodDonation donation, Organization recipientOrg, User by) {
        return reservations.saveAndFlush(new DonationReservation(donation, recipientOrg, by));
    }

    /** Asserts that the code fails and that PostgreSQL named the given constraint or index. */
    protected static void assertConstraintViolated(String constraintName, ThrowingCallable action) {
        Throwable thrown = catchThrowable(action);
        assertThat(thrown).as("expected a database error for " + constraintName).isNotNull();
        assertThat(messageChain(thrown)).contains(constraintName);
    }

    /** Asserts that the code fails because of an exception of the given type anywhere in the cause chain. */
    protected static void assertFailsWith(Class<? extends Throwable> type, ThrowingCallable action) {
        Throwable thrown = catchThrowable(action);
        assertThat(thrown).as("expected " + type.getSimpleName()).isNotNull();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return;
            }
        }
        throw new AssertionError("Expected " + type.getName() + " in cause chain but got: " + messageChain(thrown));
    }

    private static String messageChain(Throwable thrown) {
        StringBuilder sb = new StringBuilder();
        for (Throwable t = thrown; t != null; t = t.getCause()) {
            sb.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage()).append('\n');
        }
        return sb.toString();
    }
}
