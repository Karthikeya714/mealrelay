package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.IntegrationTestBase;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.ResourceNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The backend rule that unverified recipients cannot accept donations. */
class RecipientEligibilityServiceTests extends IntegrationTestBase {

    @Autowired
    private RecipientEligibilityService service;

    @Test
    void verifiedRecipientIsEligible() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);

        Organization org = service.requireVerifiedRecipient(recipient.getId());

        assertThat(org.getId()).isEqualTo(recipient.getOrganization().getId());
    }

    @Test
    void recipientsInAnyOtherStatusAreRefused() {
        for (VerificationStatus status : new VerificationStatus[]{
                VerificationStatus.PENDING, VerificationStatus.REJECTED, VerificationStatus.SUSPENDED}) {
            User recipient = saveRecipient(status);

            assertThatThrownBy(() -> service.requireVerifiedRecipient(recipient.getId()))
                    .as("status " + status)
                    .isInstanceOf(OrganizationNotVerifiedException.class);
        }
    }

    @Test
    void disabledVerifiedRecipientIsRefused() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        recipient.setEnabled(false);
        users.saveAndFlush(recipient);

        assertThatThrownBy(() -> service.requireVerifiedRecipient(recipient.getId()))
                .isInstanceOf(OrganizationNotVerifiedException.class);
    }

    @Test
    void usersWhoAreNotRecipientsAreRefused() {
        for (Role role : new Role[]{Role.DONOR, Role.VOLUNTEER, Role.ADMIN}) {
            User user = saveUser(role);

            assertThatThrownBy(() -> service.requireVerifiedRecipient(user.getId()))
                    .as("role " + role)
                    .isInstanceOf(OrganizationNotVerifiedException.class);
        }
    }

    @Test
    void unknownUserIsNotFound() {
        assertThatThrownBy(() -> service.requireVerifiedRecipient(999_999_999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void verificationStatusReflectsTheOrganization() {
        assertThat(service.verificationStatusOf(saveRecipient(VerificationStatus.PENDING).getId()))
                .isEqualTo(VerificationStatus.PENDING);
        assertThat(service.verificationStatusOf(saveUser(Role.VOLUNTEER).getId())).isNull();
    }
}
