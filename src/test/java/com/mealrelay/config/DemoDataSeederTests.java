package com.mealrelay.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.core.context.SecurityContextHolder;

class DemoDataSeederTests extends IntegrationTestBase {

    private static final String DEMO_PASSWORD = "a-demo-passphrase-1";

    @Autowired
    private DemoDataSeeder seeder;

    @Test
    void createsEveryRoleThroughTheRealServices() {
        assertThat(seeder.seed(DEMO_PASSWORD)).isTrue();

        assertThat(role(DemoDataSeeder.ADMIN_EMAIL)).isEqualTo(Role.ADMIN);
        assertThat(role(DemoDataSeeder.DONOR_ONE)).isEqualTo(Role.DONOR);
        assertThat(role(DemoDataSeeder.DONOR_TWO)).isEqualTo(Role.DONOR);
        assertThat(role(DemoDataSeeder.RECIPIENT_ONE)).isEqualTo(Role.RECIPIENT);
        assertThat(role(DemoDataSeeder.RECIPIENT_TWO)).isEqualTo(Role.RECIPIENT);
        assertThat(role(DemoDataSeeder.VOLUNTEER)).isEqualTo(Role.VOLUNTEER);
        for (String email : List.of(DemoDataSeeder.DONOR_ONE, DemoDataSeeder.RECIPIENT_ONE, DemoDataSeeder.VOLUNTEER)) {
            User user = users.findByEmail(email).orElseThrow();
            assertThat(user.isEmailVerified()).as(email).isTrue();
            assertThat(passwordEncoder.matches(DEMO_PASSWORD, user.getPasswordHash())).as(email).isTrue();
        }
    }

    @Test
    void verifiesTheRecipientOrganizationsAndLocatesThemWithoutTheNetwork() {
        seeder.seed(DEMO_PASSWORD);

        for (String email : List.of(DemoDataSeeder.RECIPIENT_ONE, DemoDataSeeder.RECIPIENT_TWO)) {
            var organization = users.findByEmail(email).orElseThrow().getOrganization();
            assertThat(organization.getVerificationStatus()).as(email).isEqualTo(VerificationStatus.VERIFIED);
            assertThat(organization.getLatitude()).as(email).isNotNull();
        }
    }

    @Test
    void createsListingsInEveryStateTheDemoNeeds() {
        seeder.seed(DEMO_PASSWORD);

        List<FoodDonation> all = donationRepository.findAll().stream()
                .filter(d -> d.getDonor().getEmail().endsWith("@example.org")).toList();
        assertThat(all).extracting(FoodDonation::getStatus)
                .containsExactlyInAnyOrder(DonationStatus.RESERVED, DonationStatus.AVAILABLE, DonationStatus.COMPLETED,
                        DonationStatus.AVAILABLE);
    }

    @Test
    void doesNothingTheSecondTime() {
        assertThat(seeder.seed(DEMO_PASSWORD)).isTrue();
        long accounts = users.count();
        long donations = donationRepository.count();

        assertThat(seeder.seed(DEMO_PASSWORD)).isFalse();

        assertThat(users.count()).isEqualTo(accounts);
        assertThat(donationRepository.count()).isEqualTo(donations);
    }

    @Test
    void seedingIsOneTransactionSoAFailureCannotLeavePartialData() throws Exception {
        // The other tests run inside the test's own transaction and cannot show this: in production each step would
        // otherwise commit separately, and the "already exists" check would then block finishing the job.
        var seed = DemoDataSeeder.class.getMethod("seed", String.class);
        assertThat(seed.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).isTrue();
    }

    @Test
    void leavesNoSignedInUserBehind() {
        seeder.seed(DEMO_PASSWORD);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void theRunnerNeedsAPasswordAndRefusesToRunInProduction() {
        MockEnvironment demo = new MockEnvironment();
        demo.setActiveProfiles("demo");
        assertThatThrownBy(() -> new DemoDataRunner(seeder, demo, " ").run(new DefaultApplicationArguments()))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MEALRELAY_DEMO_PASSWORD");

        MockEnvironment production = new MockEnvironment();
        production.setActiveProfiles("demo", "prod");
        assertThatThrownBy(() -> new DemoDataRunner(seeder, production, DEMO_PASSWORD))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("prod");

        assertThatCode(() -> new DemoDataRunner(seeder, demo, DEMO_PASSWORD).run(new DefaultApplicationArguments()))
                .doesNotThrowAnyException();
    }

    private Role role(String email) {
        return users.findByEmail(email).orElseThrow().getRole();
    }
}
