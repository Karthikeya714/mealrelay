package com.mealrelay.config;

import com.mealrelay.dto.DonationForm;
import com.mealrelay.dto.DonationView;
import com.mealrelay.dto.PickupView;
import com.mealrelay.dto.RegistrationForm;
import com.mealrelay.dto.ReservationView;
import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.StorageRequirement;
import com.mealrelay.entity.User;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.security.MealRelayUserDetails;
import com.mealrelay.service.AdminBootstrapService;
import com.mealrelay.service.DonationService;
import com.mealrelay.service.OrganizationVerificationService;
import com.mealrelay.service.PickupService;
import com.mealrelay.service.RegistrationService;
import com.mealrelay.service.ReservationService;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates a small set of <b>fictional</b> accounts and listings so the application can be explored straight away.
 * Everything goes through the real services (as the matching user), so validation, ownership rules and the audit
 * log are exercised exactly as in normal use. It does nothing unless asked: only {@link DemoDataRunner} (profile
 * "demo") calls it. Addresses use example.org and coordinates are set directly, so no network is needed.
 */
@Component
public class DemoDataSeeder {

    private static final Logger log = LoggerFactory.getLogger(DemoDataSeeder.class);

    public static final String ADMIN_EMAIL = "demo.admin@example.org";
    public static final String DONOR_ONE = "green.table@example.org";
    public static final String DONOR_TWO = "sunrise.bakery@example.org";
    public static final String RECIPIENT_ONE = "hope.kitchen@example.org";
    public static final String RECIPIENT_TWO = "city.shelter@example.org";
    public static final String VOLUNTEER = "ravi.volunteer@example.org";

    private final RegistrationService registration;
    private final AdminBootstrapService adminBootstrap;
    private final OrganizationVerificationService verification;
    private final DonationService donations;
    private final ReservationService reservations;
    private final PickupService pickups;
    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final AppProperties appProperties;
    private final Clock clock;

    public DemoDataSeeder(RegistrationService registration, AdminBootstrapService adminBootstrap,
                          OrganizationVerificationService verification, DonationService donations,
                          ReservationService reservations, PickupService pickups, UserRepository users,
                          OrganizationRepository organizations, AppProperties appProperties, Clock clock) {
        this.registration = registration;
        this.adminBootstrap = adminBootstrap;
        this.verification = verification;
        this.donations = donations;
        this.reservations = reservations;
        this.pickups = pickups;
        this.users = users;
        this.organizations = organizations;
        this.appProperties = appProperties;
        this.clock = clock;
    }

    /**
     * @param password the password for every demo account, chosen by the person running the demo
     * @return true if data was created, false if the demo data already exists
     */
    // One transaction for everything: the demo data is created completely or not at all. Without it a failure half way
    // would leave partial data, and the "already exists" check would stop the next start from finishing the job.
    @Transactional
    public boolean seed(String password) {
        if (users.existsByEmail(ADMIN_EMAIL)) {
            return false;
        }
        adminBootstrap.createAdminIfAbsent(ADMIN_EMAIL, password);
        User admin = users.findByEmail(ADMIN_EMAIL).orElseThrow();

        User meera = account(password, Role.DONOR, "Meera Rao", DONOR_ONE,
                "Green Table Restaurant", "12 Demo Street", "Hyderabad");
        User arjun = account(password, Role.DONOR, "Arjun Nair", DONOR_TWO,
                "Sunrise Bakery", "45 Demo Avenue", "Hyderabad");
        User sana = account(password, Role.RECIPIENT, "Sana Iqbal", RECIPIENT_ONE,
                "Hope Community Kitchen", "8 Demo Road", "Hyderabad");
        User daniel = account(password, Role.RECIPIENT, "Daniel Joseph", RECIPIENT_TWO,
                "City Shelter Trust", "27 Demo Lane", "Hyderabad");
        account(password, Role.VOLUNTEER, "Ravi Kumar", VOLUNTEER, null, null, null);

        profile(sana, "17.4399", "78.4983", 25, true, FoodCategory.COOKED_MEALS, FoodCategory.BAKERY);
        profile(daniel, "17.3616", "78.4747", 30, true, FoodCategory.COOKED_MEALS, FoodCategory.FRUIT_AND_VEGETABLES,
                FoodCategory.BAKERY);
        runAs(admin, () -> {
            verification.verify(sana.getOrganization().getId(), admin.getId());
            verification.verify(daniel.getOrganization().getId(), admin.getId());
            return null;
        });

        DonationView biryani = listing(meera, "Vegetable biryani, 40 portions", FoodCategory.COOKED_MEALS, "40",
                QuantityUnit.PORTION, StorageRequirement.HOT_HELD, 8, "Freshly cooked after a lunch event, sealed containers.",
                "Keep above 60 C until pickup. Eat within 4 hours.", "Contains dairy (raita). No nuts.",
                "12 Demo Street", "17.4126", "78.4482");
        listing(meera, "Mixed fruit and salad boxes", FoodCategory.FRUIT_AND_VEGETABLES, "18",
                QuantityUnit.KILOGRAM, StorageRequirement.REFRIGERATED, 30, "Cut fruit and salad packs, unopened.",
                "Keep refrigerated. Use within 24 hours.", "No known allergens.", "12 Demo Street", "17.4126", "78.4482");
        DonationView bread = listing(arjun, "Fresh bread loaves and buns", FoodCategory.BAKERY, "60",
                QuantityUnit.ITEM, StorageRequirement.AMBIENT, 36, "Baked this morning, unsold at close.",
                "Room temperature, best eaten tomorrow.", "Contains wheat, milk and eggs.",
                "45 Demo Avenue", "17.4326", "78.4071");
        listing(arjun, "Milk and yoghurt cartons", FoodCategory.DAIRY, "30", QuantityUnit.LITRE,
                StorageRequirement.REFRIGERATED, 48, "Sealed cartons, two days before the use-by date.",
                "Keep at 4 C or below.", "Contains milk.", "45 Demo Avenue", "17.4326", "78.4071");

        // One delivery is already confirmed (so the analytics have a real, per-unit number) and one reservation is
        // waiting for a volunteer on the pickup board.
        ReservationView breadReservation = runAs(daniel, () -> reservations.reserve(daniel.getId(), bread.id()));
        PickupView pickup = runAs(daniel, () -> pickups.arrangeSelfCollection(daniel.getId(), breadReservation.id()));
        runAs(daniel, () -> pickups.markPickedUp(daniel.getId(), pickup.id()));
        runAs(daniel, () -> pickups.confirmSelfDelivery(daniel.getId(), pickup.id(), new BigDecimal("58"),
                "Two loaves were crushed in transport."));
        runAs(sana, () -> reservations.reserve(sana.getId(), biryani.id()));

        log.info("Demo data created: 1 admin, 2 donors, 2 recipients, 1 volunteer, 4 listings");
        return true;
    }

    private User account(String password, Role role, String name, String email, String organization, String address,
                         String city) {
        RegistrationForm form = new RegistrationForm();
        form.setRole(role);
        form.setDisplayName(name);
        form.setEmail(email);
        form.setPassword(password);
        form.setConfirmPassword(password);
        form.setOrganizationName(organization);
        form.setAddressLine(address);
        form.setCity(city);
        User user = registration.register(form);
        user.markEmailVerified(clock.instant()); // fictional addresses: there is no mailbox to confirm
        return users.saveAndFlush(user);
    }

    private void profile(User recipient, String latitude, String longitude, int maxTravelKm, boolean refrigeration,
                         FoodCategory... categories) {
        Organization organization = recipient.getOrganization();
        organization.setCoordinates(new BigDecimal(latitude), new BigDecimal(longitude));
        organization.setMatchingProfile(maxTravelKm, refrigeration, false,
                categories.length == 0 ? EnumSet.noneOf(FoodCategory.class) : EnumSet.of(categories[0], categories));
        organization.setContactPhone("+91 90000 00000");
        organizations.saveAndFlush(organization);
    }

    private DonationView listing(User donor, String title, FoodCategory category, String quantity, QuantityUnit unit,
                                 StorageRequirement storage, int hoursToDeadline, String description, String handling,
                                 String allergens, String address, String latitude, String longitude) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), appProperties.timeZone()).truncatedTo(ChronoUnit.MINUTES);
        DonationForm form = new DonationForm();
        form.setTitle(title);
        form.setDescription(description);
        form.setFoodCategory(category);
        form.setQuantity(new BigDecimal(quantity));
        form.setUnit(unit);
        form.setPreparedAt(now.minusHours(1));
        form.setStorageRequirement(storage);
        form.setHandlingNotes(handling);
        form.setAllergenInfo(allergens);
        form.setPickupAddressLine(address);
        form.setPickupCity("Hyderabad");
        form.setPickupDeadline(now.plusHours(hoursToDeadline));
        form.setDeviceLatitude(new BigDecimal(latitude));
        form.setDeviceLongitude(new BigDecimal(longitude));
        return runAs(donor, () -> {
            DonationView draft = donations.create(donor.getId(), form);
            return donations.publish(donor.getId(), draft.id());
        });
    }

    /** Runs one service call as the given user, exactly as if they were signed in. */
    private <T> T runAs(User user, Supplier<T> action) {
        MealRelayUserDetails details = MealRelayUserDetails.from(user);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(details, null,
                details.getAuthorities()));
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContextHolder.setContext(context);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
