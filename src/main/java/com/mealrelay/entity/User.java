package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Locale;

/**
 * Login identity. Holds only what is needed to sign in and show a name: email, password hash,
 * display name and role. No phone, address or date of birth is stored here.
 */
@Entity
@Table(name = "users")
public class User extends BaseEntity {

    @NotBlank
    @Email
    @Size(max = 254)
    @Column(nullable = false, length = 254)
    private String email;

    /** BCrypt hash (set in Phase 2). Never a plaintext password. */
    @NotBlank
    @Size(max = 100)
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

    @NotBlank
    @Size(max = 100)
    @Column(name = "display_name", nullable = false, length = 100)
    private String displayName;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id")
    private Organization organization;

    @Column(nullable = false)
    private boolean enabled = true;

    /** When an administrator suspended the account (null if it is not suspended). */
    @Column(name = "suspended_at")
    private Instant suspendedAt;

    @Size(max = 500)
    @Column(name = "suspension_reason", length = 500)
    private String suspensionReason;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "suspended_by_user_id")
    private User suspendedBy;

    protected User() {
    }

    public User(String email, String passwordHash, String displayName, Role role) {
        this.email = normalize(email);
        this.passwordHash = passwordHash;
        this.displayName = displayName;
        this.role = role;
    }

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    public String getEmail() {
        return email;
    }

    /** Emails are stored trimmed and lowercase so uniqueness is case-insensitive. */
    public void setEmail(String email) {
        this.email = normalize(email);
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public Role getRole() {
        return role;
    }

    public Organization getOrganization() {
        return organization;
    }

    public void setOrganization(Organization organization) {
        this.organization = organization;
    }

    public Instant getSuspendedAt() {
        return suspendedAt;
    }

    public String getSuspensionReason() {
        return suspensionReason;
    }

    public User getSuspendedBy() {
        return suspendedBy;
    }

    /** Stops the account from signing in and records who did it, when and why. */
    public void suspend(User admin, String reason, Instant at) {
        this.enabled = false;
        this.suspendedBy = admin;
        this.suspensionReason = reason;
        this.suspendedAt = at;
    }

    /** Lets the account sign in again and clears the suspension record. */
    public void reactivate() {
        this.enabled = true;
        this.suspendedBy = null;
        this.suspensionReason = null;
        this.suspendedAt = null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
