package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.dto.RegistrationForm;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.RegistrationValidationException;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class RegistrationServiceTests extends IntegrationTestBase {

    @Autowired
    private RegistrationService registrationService;

    private Map<String, String> errorsOf(RegistrationForm form) {
        RegistrationValidationException e = org.junit.jupiter.api.Assertions.assertThrows(
                RegistrationValidationException.class, () -> registrationService.register(form));
        return e.getErrors();
    }

    @Test
    void registersVolunteerWithoutOrganization() {
        User user = registrationService.register(validForm(Role.VOLUNTEER));

        assertThat(user.getId()).isNotNull();
        assertThat(user.getRole()).isEqualTo(Role.VOLUNTEER);
        assertThat(user.getOrganization()).isNull();
        assertThat(user.isEnabled()).isTrue();
    }

    @Test
    void passwordIsStoredAsBcryptHashNeverPlaintext() {
        RegistrationForm form = validForm(Role.DONOR);

        User stored = users.findById(registrationService.register(form).getId()).orElseThrow();

        assertThat(stored.getPasswordHash()).isNotEqualTo(PASSWORD).doesNotContain(PASSWORD);
        assertThat(stored.getPasswordHash()).startsWith("$2");
        assertThat(passwordEncoder.matches(PASSWORD, stored.getPasswordHash())).isTrue();
    }

    @Test
    void sameRawPasswordProducesDifferentHashesForDifferentUsers() {
        String first = registrationService.register(validForm(Role.VOLUNTEER)).getPasswordHash();
        String second = registrationService.register(validForm(Role.VOLUNTEER)).getPasswordHash();

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void recipientGetsPendingRecipientOrganization() {
        User user = registrationService.register(validForm(Role.RECIPIENT));

        Organization organization = user.getOrganization();
        assertThat(organization.getOrganizationType()).isEqualTo(OrganizationType.RECIPIENT);
        assertThat(organization.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
        assertThat(organization.getName()).isEqualTo("Hope Kitchen");
    }

    @Test
    void donorMayRegisterWithoutOrganization() {
        long before = organizations.count();

        User user = registrationService.register(validForm(Role.DONOR));

        assertThat(user.getOrganization()).isNull();
        assertThat(organizations.count()).isEqualTo(before);
    }

    @Test
    void donorWithOrganizationDetailsGetsDonorOrganization() {
        RegistrationForm form = validForm(Role.DONOR);
        form.setOrganizationName("Corner Bakery");
        form.setAddressLine("3 Baker Street");
        form.setCity("Pune");

        User user = registrationService.register(form);

        assertThat(user.getOrganization().getOrganizationType()).isEqualTo(OrganizationType.DONOR);
    }

    @Test
    void donorWithPartialOrganizationDetailsIsRejected() {
        RegistrationForm form = validForm(Role.DONOR);
        form.setOrganizationName("Corner Bakery");

        assertThat(errorsOf(form)).containsKeys("addressLine", "city");
    }

    @Test
    void volunteerOrganizationFieldsAreIgnored() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setOrganizationName("Ignored");
        long before = organizations.count();

        User user = registrationService.register(form);

        assertThat(user.getOrganization()).isNull();
        assertThat(organizations.count()).isEqualTo(before);
    }

    @Test
    void adminCannotBeChosenDuringRegistration() {
        RegistrationForm form = validForm(Role.ADMIN);
        long usersBefore = users.count();

        assertThat(errorsOf(form)).containsKey("role");

        assertThat(users.count()).isEqualTo(usersBefore);
        assertThat(users.existsByEmail(form.getEmail())).isFalse();
    }

    @Test
    void missingRoleIsRejected() {
        RegistrationForm form = validForm(Role.DONOR);
        form.setRole(null);

        assertThat(errorsOf(form)).containsKey("role");
    }

    @Test
    void recipientWithoutOrganizationDetailsIsRejectedAndNothingIsSaved() {
        RegistrationForm form = validForm(Role.RECIPIENT);
        form.setOrganizationName(" ");
        form.setAddressLine(null);
        form.setCity("");
        long usersBefore = users.count();
        long orgsBefore = organizations.count();

        assertThat(errorsOf(form)).containsKeys("organizationName", "addressLine", "city");

        assertThat(users.count()).isEqualTo(usersBefore);
        assertThat(organizations.count()).isEqualTo(orgsBefore);
    }

    @Test
    void duplicateEmailIsRejectedIgnoringCaseAndSpaces() {
        RegistrationForm first = validForm(Role.VOLUNTEER);
        registrationService.register(first);

        RegistrationForm second = validForm(Role.DONOR);
        second.setEmail("  " + first.getEmail().toUpperCase() + " ");

        assertThat(errorsOf(second)).containsKey("email");
    }

    @Test
    void emailIsStoredTrimmedAndLowercase() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setEmail("  Mixed.Case@Example.TEST ");

        assertThat(registrationService.register(form).getEmail()).isEqualTo("mixed.case@example.test");
    }

    @Test
    void invalidEmailIsRejected() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setEmail("not-an-email");

        assertThat(errorsOf(form)).containsKey("email");
    }

    @Test
    void shortPasswordIsRejected() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setPassword("short1");
        form.setConfirmPassword("short1");

        assertThat(errorsOf(form)).containsKey("password");
    }

    @Test
    void passwordLongerThanBcryptLimitIsRejected() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setPassword("x".repeat(73));
        form.setConfirmPassword("x".repeat(73));

        assertThat(errorsOf(form)).containsKey("password");
    }

    @Test
    void mismatchedPasswordConfirmationIsRejected() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setConfirmPassword("a-different-password");

        assertThat(errorsOf(form)).containsKey("confirmPassword");
    }

    @Test
    void blankNameIsRejected() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setDisplayName("   ");

        assertThat(errorsOf(form)).containsKey("displayName");
    }

    @Test
    void tooLongFieldsAreRejectedBeforeReachingTheDatabase() {
        RegistrationForm form = validForm(Role.RECIPIENT);
        form.setOrganizationName("x".repeat(151));
        form.setDisplayName("y".repeat(101));

        assertThat(errorsOf(form)).containsKeys("organizationName", "displayName");
    }

    @Test
    void errorMessagesNeverContainThePassword() {
        RegistrationForm form = validForm(Role.VOLUNTEER);
        form.setPassword("secret-pw-1");
        form.setConfirmPassword("secret-pw-2");

        assertThat(errorsOf(form).values()).noneMatch(m -> m.contains("secret-pw"));
        assertThatThrownBy(() -> registrationService.register(form)).hasMessageNotContaining("secret-pw");
    }
}
