package com.mealrelay.service;

import com.mealrelay.dto.RecipientProfileForm;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.ProfileValidationException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets a recipient describe where it is and what it can store, so donations can be matched and explained.
 * The organization is always the acting user's own (never taken from the request), and a recipient may
 * edit its profile while its verification is still pending.
 */
@Service
public class RecipientProfileService {

    private static final Logger log = LoggerFactory.getLogger(RecipientProfileService.class);

    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final AuditLogRepository auditLogs;
    private final Validator validator;

    public RecipientProfileService(UserRepository users, OrganizationRepository organizations,
                                   AuditLogRepository auditLogs, Validator validator) {
        this.users = users;
        this.organizations = organizations;
        this.auditLogs = auditLogs;
        this.validator = validator;
    }

    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public RecipientProfileForm get(Long userId) {
        Organization organization = requireOwnOrganization(userId);
        RecipientProfileForm form = new RecipientProfileForm();
        form.setLatitude(organization.getLatitude());
        form.setLongitude(organization.getLongitude());
        form.setMaxTravelKm(organization.getMaxTravelKm());
        form.setHasRefrigeration(organization.isHasRefrigeration());
        form.setHasFreezer(organization.isHasFreezer());
        form.setPreferredCategories(organization.getPreferredCategories());
        form.setContactPhone(organization.getContactPhone());
        return form;
    }

    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional
    public void update(Long userId, RecipientProfileForm form) {
        Organization organization = requireOwnOrganization(userId);
        throwIfInvalid(validate(form));

        organization.setCoordinates(form.getLatitude(), form.getLongitude());
        organization.setMatchingProfile(form.getMaxTravelKm(), form.isHasRefrigeration(), form.isHasFreezer(),
                form.getPreferredCategories());
        String phone = form.getContactPhone() == null ? "" : form.getContactPhone().trim();
        organization.setContactPhone(phone.isEmpty() ? null : phone);
        organizations.saveAndFlush(organization);

        User actor = users.getReferenceById(userId);
        auditLogs.save(new AuditLog(actor, "RECIPIENT_PROFILE_UPDATED", "Organization", organization.getId(),
                "located=" + (form.getLatitude() != null) + ", refrigeration=" + form.isHasRefrigeration()
                        + ", freezer=" + form.isHasFreezer()));
        log.info("User id={} updated the matching profile of organization id={}", userId, organization.getId());
    }

    /** True when the recipient has entered coordinates, so distances can be calculated. */
    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public boolean hasLocation(Long userId) {
        Organization organization = requireOwnOrganization(userId);
        return organization.getLatitude() != null && organization.getLongitude() != null;
    }

    private Organization requireOwnOrganization(Long userId) {
        User user = users.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
        Organization organization = user.getOrganization();
        if (user.getRole() != Role.RECIPIENT || organization == null
                || organization.getOrganizationType() != OrganizationType.RECIPIENT) {
            throw new AccessDeniedException("Only recipient organizations have a matching profile");
        }
        return organization;
    }

    private Map<String, String> validate(RecipientProfileForm form) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (ConstraintViolation<RecipientProfileForm> violation : validator.validate(form)) {
            errors.putIfAbsent(violation.getPropertyPath().toString(), violation.getMessage());
        }
        if ((form.getLatitude() == null) != (form.getLongitude() == null)) {
            errors.putIfAbsent(form.getLatitude() == null ? "latitude" : "longitude",
                    "Enter both latitude and longitude, or leave both empty");
        }
        return errors;
    }

    private static void throwIfInvalid(Map<String, String> errors) {
        if (!errors.isEmpty()) {
            throw new ProfileValidationException(errors);
        }
    }
}
