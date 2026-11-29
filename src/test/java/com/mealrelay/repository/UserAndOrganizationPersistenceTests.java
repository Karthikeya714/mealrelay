package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class UserAndOrganizationPersistenceTests extends PersistenceTestBase {

    @Test
    void savesAndLoadsUserWithOrganization() {
        Organization org = savedOrganization(OrganizationType.RECIPIENT);
        User saved = savedRecipientUser(org);
        em.clear();

        User loaded = users.findById(saved.getId()).orElseThrow();

        assertThat(loaded.getRole()).isEqualTo(Role.RECIPIENT);
        assertThat(loaded.getOrganization().getId()).isEqualTo(org.getId());
        assertThat(loaded.isEnabled()).isTrue();
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getVersion()).isZero();
    }

    @Test
    void supportsAllFourRoles() {
        for (Role role : Role.values()) {
            if (role == Role.RECIPIENT) {
                continue; // recipients need an organization; covered by the other tests
            }
            assertThat(savedUser(role).getRole()).isEqualTo(role);
        }
    }

    @Test
    void emailIsStoredLowercaseAndFoundCaseInsensitivelyByNormalizedValue() {
        users.saveAndFlush(new User("  Mixed.Case@Example.TEST ", "hash-placeholder", "Mixed", Role.DONOR));
        em.clear();

        assertThat(users.findByEmail("mixed.case@example.test")).isPresent();
        assertThat(users.existsByEmail("mixed.case@example.test")).isTrue();
    }

    @Test
    void duplicateEmailIsRejectedEvenWithDifferentCase() {
        users.saveAndFlush(new User("dup@example.test", "hash-placeholder", "First", Role.DONOR));

        assertConstraintViolated("uq_users_email", () ->
                users.saveAndFlush(new User("DUP@example.test", "hash-placeholder", "Second", Role.VOLUNTEER)));
    }

    @Test
    void databaseRejectsUppercaseEmailInsertedDirectly() {
        assertConstraintViolated("ck_users_email_lowercase", () -> jdbc.update(
                "INSERT INTO users (email, password_hash, display_name, role) VALUES (?, ?, ?, ?)",
                "Upper@Example.test", "hash-placeholder", "Direct", "DONOR"));
    }

    @Test
    void invalidEmailFailsBeanValidation() {
        assertFailsWith(ConstraintViolationException.class, () ->
                users.saveAndFlush(new User("not-an-email", "hash-placeholder", "Bad", Role.DONOR)));
    }

    @Test
    void blankDisplayNameFailsBeanValidation() {
        assertFailsWith(ConstraintViolationException.class, () ->
                users.saveAndFlush(new User("blank@example.test", "hash-placeholder", "  ", Role.DONOR)));
    }

    @Test
    void recipientWithoutOrganizationIsRejectedByDatabase() {
        assertConstraintViolated("ck_users_recipient_has_organization", () ->
                users.saveAndFlush(new User("norg@example.test", "hash-placeholder", "No Org", Role.RECIPIENT)));
    }

    @Test
    void databaseRejectsUnknownRole() {
        assertConstraintViolated("ck_users_role", () -> jdbc.update(
                "INSERT INTO users (email, password_hash, display_name, role) VALUES (?, ?, ?, ?)",
                "badrole@example.test", "hash-placeholder", "Bad Role", "SUPERUSER"));
    }

    @Test
    void newOrganizationDefaultsToPendingVerification() {
        Organization org = savedOrganization(OrganizationType.RECIPIENT);
        em.clear();

        Organization loaded = organizations.findById(org.getId()).orElseThrow();

        assertThat(loaded.getVerificationStatus()).isEqualTo(VerificationStatus.PENDING);
        assertThat(loaded.getVerifiedAt()).isNull();
    }

    @Test
    void recordsWhoVerifiedAnOrganization() {
        User admin = savedUser(Role.ADMIN);
        Organization verified = savedVerifiedRecipientOrganization(admin);
        em.clear();

        assertThat(organizations.findByOrganizationTypeAndVerificationStatus(
                OrganizationType.RECIPIENT, VerificationStatus.VERIFIED))
                .extracting(Organization::getId).contains(verified.getId());
        Organization loaded = organizations.findById(verified.getId()).orElseThrow();
        assertThat(loaded.getVerifiedBy().getId()).isEqualTo(admin.getId());
        assertThat(loaded.getVerifiedAt()).isNotNull();
    }

    @Test
    void verifiedOrganizationWithoutTimestampIsRejected() {
        Organization org = savedOrganization(OrganizationType.RECIPIENT);
        org.markVerification(VerificationStatus.VERIFIED, null, null);

        assertConstraintViolated("ck_organizations_verified_has_timestamp", () -> organizations.saveAndFlush(org));
    }

    @Test
    void organizationWithOnlyLatitudeIsRejected() {
        Organization org = savedOrganization(OrganizationType.DONOR);
        org.setCoordinates(new BigDecimal("18.520430"), null);

        assertConstraintViolated("ck_organizations_coordinates_together", () -> organizations.saveAndFlush(org));
    }

    @Test
    void organizationWithOutOfRangeLatitudeFailsBeanValidation() {
        Organization org = savedOrganization(OrganizationType.DONOR);
        org.setCoordinates(new BigDecimal("91.000000"), new BigDecimal("73.856744"));

        assertFailsWith(ConstraintViolationException.class, () -> organizations.saveAndFlush(org));
    }

    @Test
    void organizationRowsCannotBeDeletedWhileUsersReferenceThem() {
        Organization org = savedOrganization(OrganizationType.RECIPIENT);
        savedRecipientUser(org);

        assertConstraintViolated("users_organization_id_fkey", () ->
                jdbc.update("DELETE FROM organizations WHERE id = ?", org.getId()));
    }
}
