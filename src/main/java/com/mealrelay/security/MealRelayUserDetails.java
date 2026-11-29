package com.mealrelay.security;

import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * The signed-in user as Spring Security sees it. It keeps ids, not entities, so no lazy JPA
 * objects live in the HTTP session. The password hash is erased after authentication.
 * It has no toString on purpose, so credentials cannot reach logs.
 */
public class MealRelayUserDetails implements UserDetails, CredentialsContainer {

    private static final long serialVersionUID = 1L;

    private final Long id;
    private final String email;
    private final String displayName;
    private final Role role;
    private final Long organizationId;
    private final boolean enabled;
    private String passwordHash;

    public MealRelayUserDetails(Long id, String email, String passwordHash, String displayName,
                                Role role, Long organizationId, boolean enabled) {
        this.id = id;
        this.email = email;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.role = role;
        this.organizationId = organizationId;
        this.enabled = enabled;
    }

    public static MealRelayUserDetails from(User user) {
        Long organizationId = user.getOrganization() == null ? null : user.getOrganization().getId();
        return new MealRelayUserDetails(user.getId(), user.getEmail(), user.getPasswordHash(),
                user.getDisplayName(), user.getRole(), organizationId, user.isEnabled());
    }

    public Long getId() {
        return id;
    }

    public String getDisplayName() {
        return displayName;
    }

    public Role getRole() {
        return role;
    }

    public Long getOrganizationId() {
        return organizationId;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role.name()));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    /** The login name is the (lowercase) email. */
    @Override
    public String getUsername() {
        return email;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public void eraseCredentials() {
        this.passwordHash = null;
    }
}
