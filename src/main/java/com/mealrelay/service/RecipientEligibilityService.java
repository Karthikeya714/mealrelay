package com.mealrelay.service;

import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.OrganizationNotVerifiedException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The backend rule "only verified recipient organizations may accept donations".
 * Donation reservation (Phase 5) must call {@link #requireVerifiedRecipient(Long)} before acting;
 * the rule is read from the database each time, never from the browser or the session.
 */
@Service
public class RecipientEligibilityService {

    private final UserRepository users;

    public RecipientEligibilityService(UserRepository users) {
        this.users = users;
    }

    /**
     * @return the user's verified recipient organization
     * @throws OrganizationNotVerifiedException if the user is not an enabled recipient whose
     *                                          organization is VERIFIED
     */
    @Transactional(readOnly = true)
    public Organization requireVerifiedRecipient(Long userId) {
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        Organization organization = user.getOrganization();
        boolean eligible = user.getRole() == Role.RECIPIENT
                && user.isEnabled()
                && organization != null
                && organization.getOrganizationType() == OrganizationType.RECIPIENT
                && organization.getVerificationStatus() == VerificationStatus.VERIFIED;
        if (!eligible) {
            throw new OrganizationNotVerifiedException("Your organization must be verified before accepting donations");
        }
        return organization;
    }

    /** Status shown on the recipient home page; null if the user has no organization. */
    @Transactional(readOnly = true)
    public VerificationStatus verificationStatusOf(Long userId) {
        User user = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("User not found"));
        return user.getOrganization() == null ? null : user.getOrganization().getVerificationStatus();
    }
}
