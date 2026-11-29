package com.mealrelay.service;

import com.mealrelay.dto.RegistrationForm;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.RegistrationValidationException;
import com.mealrelay.repository.OrganizationRepository;
import com.mealrelay.repository.UserRepository;
import jakarta.validation.Validator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public self-registration. All rules live here (not in the controller or the template), so they
 * hold no matter who calls the service. ADMIN accounts can never be created through this service.
 */
@Service
public class RegistrationService {

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);

    /** Roles a visitor may choose. ADMIN is deliberately absent. */
    static final Set<Role> SELF_REGISTRATION_ROLES = EnumSet.of(Role.DONOR, Role.RECIPIENT, Role.VOLUNTEER);

    private final UserRepository users;
    private final OrganizationRepository organizations;
    private final PasswordEncoder passwordEncoder;
    private final Validator validator;

    public RegistrationService(UserRepository users, OrganizationRepository organizations,
                               PasswordEncoder passwordEncoder, Validator validator) {
        this.users = users;
        this.organizations = organizations;
        this.passwordEncoder = passwordEncoder;
        this.validator = validator;
    }

    /**
     * Creates the account (and its organization profile, when one applies).
     *
     * @throws RegistrationValidationException with field-level messages when any rule is broken;
     *                                         nothing is saved in that case
     */
    @Transactional
    public User register(RegistrationForm form) {
        // Normalize first so stray spaces or capitals are not treated as a different (or invalid) email.
        String email = normalizeEmail(form.getEmail());
        form.setEmail(email);
        Map<String, String> errors = validate(form, email);
        if (!errors.isEmpty()) {
            throw new RegistrationValidationException(errors);
        }

        Role role = form.getRole();
        User user = new User(email, passwordEncoder.encode(form.getPassword()), form.getDisplayName().trim(), role);
        if (needsOrganization(role, form)) {
            OrganizationType type = role == Role.RECIPIENT ? OrganizationType.RECIPIENT : OrganizationType.DONOR;
            Organization organization = organizations.save(new Organization(form.getOrganizationName().trim(),
                    type, form.getAddressLine().trim(), form.getCity().trim()));
            user.setOrganization(organization);
        }
        try {
            User saved = users.saveAndFlush(user);
            log.info("Registered user id={} role={}", saved.getId(), saved.getRole());
            return saved;
        } catch (DataIntegrityViolationException e) {
            // Two sign-ups with the same email raced; the unique index decided. Never log the form.
            throw new RegistrationValidationException(Map.of("email", "An account with this email already exists"));
        }
    }

    private Map<String, String> validate(RegistrationForm form, String email) {
        Map<String, String> errors = new LinkedHashMap<>();
        validator.validate(form).forEach(v -> errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));

        Role role = form.getRole();
        if (role != null && !SELF_REGISTRATION_ROLES.contains(role)) {
            errors.put("role", "Please choose a valid account type");
        }
        if (form.getPassword() != null && !form.getPassword().equals(form.getConfirmPassword())) {
            errors.putIfAbsent("confirmPassword", "Passwords do not match");
        }
        if (!errors.containsKey("password")) {
            PasswordPolicy.violation(form.getPassword(), email)
                    .ifPresent(message -> errors.put("password", message));
        }
        if (role != null && SELF_REGISTRATION_ROLES.contains(role) && needsOrganization(role, form)) {
            requireText(errors, "organizationName", form.getOrganizationName(), "Please enter the organization name");
            requireText(errors, "addressLine", form.getAddressLine(), "Please enter the organization address");
            requireText(errors, "city", form.getCity(), "Please enter the city");
        }
        if (!errors.containsKey("email") && users.existsByEmail(email)) {
            errors.put("email", "An account with this email already exists");
        }
        return errors;
    }

    /** Recipients always need an organization. Donors only if they filled in any organization detail. */
    private static boolean needsOrganization(Role role, RegistrationForm form) {
        if (role == Role.RECIPIENT) {
            return true;
        }
        return role == Role.DONOR
                && (hasText(form.getOrganizationName()) || hasText(form.getAddressLine()) || hasText(form.getCity()));
    }

    private static void requireText(Map<String, String> errors, String field, String value, String message) {
        if (!hasText(value)) {
            errors.putIfAbsent(field, message);
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }
}
