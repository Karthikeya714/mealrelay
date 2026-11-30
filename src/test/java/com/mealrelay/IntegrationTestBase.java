package com.mealrelay;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.DonationForm;
import com.mealrelay.dto.RegistrationForm;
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
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.security.MealRelayUserDetails;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.transaction.annotation.Transactional;

/**
 * Full application context against the real PostgreSQL test database. Every test runs in a
 * transaction that is rolled back, including requests made through MockMvc (same thread).
 */
@SpringBootTest
@org.springframework.context.annotation.Import(TestMailConfig.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
public abstract class IntegrationTestBase {

    /** A throwaway test password, not a real credential. */
    protected static final String PASSWORD = "correct-horse-battery";

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @Autowired
    protected MockMvc mockMvc;
    @Autowired
    protected UserRepository users;
    @Autowired
    protected OrganizationRepository organizations;
    @Autowired
    protected AuditLogRepository auditLogs;
    @Autowired
    protected PasswordEncoder passwordEncoder;
    @Autowired
    protected FoodDonationRepository donationRepository;
    @Autowired
    protected AppProperties appProperties;

    protected ZoneId zone() {
        return appProperties.timeZone();
    }

    /** A complete, valid donation form: prepared an hour ago, safe to collect for four more hours. */
    protected DonationForm validDonationForm() {
        LocalDateTime now = LocalDateTime.now(zone()).truncatedTo(ChronoUnit.MINUTES);
        DonationForm form = new DonationForm();
        form.setTitle("Vegetable curry");
        form.setDescription("Freshly cooked");
        form.setFoodCategory(FoodCategory.COOKED_MEALS);
        form.setQuantity(new BigDecimal("12.500"));
        form.setUnit(QuantityUnit.KILOGRAM);
        form.setPreparedAt(now.minusHours(1));
        form.setStorageRequirement(StorageRequirement.HOT_HELD);
        form.setHandlingNotes("Kept above 60C in insulated containers");
        form.setAllergenInfo("None");
        form.setPickupAddressLine("5 Market Road");
        form.setPickupCity("Pune");
        form.setPickupDeadline(now.plusHours(4));
        return form;
    }

    /** Saves a donation directly (bypassing the service) in any status, for setting up test situations. */
    protected FoodDonation saveDonation(User donor, DonationStatus status) {
        Instant now = Instant.now();
        FoodDonation donation = new FoodDonation(donor, "Donation " + COUNTER.incrementAndGet(),
                FoodCategory.COOKED_MEALS, new BigDecimal("5.000"), QuantityUnit.KILOGRAM,
                now.minus(2, ChronoUnit.HOURS), StorageRequirement.AMBIENT, "1 Test Street", "Pune",
                now.plus(3, ChronoUnit.HOURS));
        donation.setHandlingNotes("Handled safely");
        donation.setAllergenInfo("None");
        donation.setStatus(status);
        if (status == DonationStatus.REJECTED) {
            donation.setRejectionReason("Not suitable");
        }
        return donationRepository.saveAndFlush(donation);
    }

    protected static String uniqueEmail(String prefix) {
        return prefix + COUNTER.incrementAndGet() + "@example.test";
    }

    protected User saveUser(Role role) {
        User user = new User(uniqueEmail(role.name().toLowerCase()), passwordEncoder.encode(PASSWORD),
                "Test " + role, role);
        user.markEmailVerified(Instant.now());
        return users.saveAndFlush(user);
    }

    protected Organization saveRecipientOrganization(VerificationStatus status) {
        Organization organization = new Organization("Org " + COUNTER.incrementAndGet(),
                OrganizationType.RECIPIENT, "1 Main Street", "Pune");
        if (status != VerificationStatus.PENDING) {
            organization.markVerification(status, null, Instant.now());
        }
        return organizations.saveAndFlush(organization);
    }

    protected User saveRecipient(VerificationStatus status) {
        User user = new User(uniqueEmail("recipient"), passwordEncoder.encode(PASSWORD), "Test RECIPIENT",
                Role.RECIPIENT);
        user.markEmailVerified(Instant.now());
        user.setOrganization(saveRecipientOrganization(status));
        return users.saveAndFlush(user);
    }

    /** Makes the request run as this user, with the same principal type the real login produces. */
    protected static RequestPostProcessor signedIn(User user) {
        return SecurityMockMvcRequestPostProcessors.user(MealRelayUserDetails.from(user));
    }

    protected static RegistrationForm validForm(Role role) {
        RegistrationForm form = new RegistrationForm();
        form.setDisplayName("Asha Patel");
        form.setEmail(uniqueEmail("new"));
        form.setPassword(PASSWORD);
        form.setConfirmPassword(PASSWORD);
        form.setRole(role);
        if (role == Role.RECIPIENT) {
            form.setOrganizationName("Hope Kitchen");
            form.setAddressLine("12 River Road");
            form.setCity("Pune");
        }
        return form;
    }
}
