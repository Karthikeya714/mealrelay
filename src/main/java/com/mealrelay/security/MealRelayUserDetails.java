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
    private final boolean emailVerified;
    private final boolean mfaEnabled;
    private final long securityStamp;
    private String passwordHash;

    public MealRelayUserDetails(Long id, String email, String passwordHash, String displayName,
                                Role role, Long organizationId, boolean enabled) {
        this(id, email, passwordHash, displayName, role, organizationId, enabled, true, false, 0);
    }

    public MealRelayUserDetails(Long id, String email, String passwordHash, String displayName,
                                Role role, Long organizationId, boolean enabled, boolean emailVerified,
                                boolean mfaEnabled, long securityStamp) {
        this.emailVerified = emailVerified;
        this.mfaEnabled = mfaEnabled;
        this.securityStamp = securityStamp;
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
                user.getDisplayName(), user.getRole(), organizationId, user.isEnabled(), user.isEmailVerified(),
                user.isMfaEnabled(), user.getSecurityStamp());
    }

    public Long getId() {
        return id;
    }

    public boolean isEmailVerified() {
        return emailVerified;
    }

    /** True if this person must also give an authenticator code before the sign-in is complete. */
    public boolean isMfaEnabled() {
        return mfaEnabled;
    }

    /** The user's security stamp when the session started; a password reset makes it out of date. */
    public long getSecurityStamp() {
        return securityStamp;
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
