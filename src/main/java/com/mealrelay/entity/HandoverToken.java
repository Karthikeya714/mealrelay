package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/**
 * The secret behind a delivery QR code. Only the SHA-256 hash of the token is stored. A token can be used once,
 * expires, and is revoked when a newer code is made for the same assignment.
 */
@Entity
@Table(name = "handover_tokens")
public class HandoverToken extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_id", nullable = false)
    private PickupAssignment assignment;

    @NotNull
    @Size(min = 64, max = 64)
    @Column(name = "token_hash", nullable = false, length = 64, updatable = false)
    private String tokenHash;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by_user_id", nullable = false)
    private User createdBy;

    @NotNull
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "used_by_user_id")
    private User usedBy;

    @Column(name = "revoked_at")
    private Instant revokedAt;

    protected HandoverToken() {
    }

    public HandoverToken(PickupAssignment assignment, String tokenHash, User createdBy, Instant expiresAt) {
        this.assignment = assignment;
        this.tokenHash = tokenHash;
        this.createdBy = createdBy;
        this.expiresAt = expiresAt;
    }

    public PickupAssignment getAssignment() {
        return assignment;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getUsedAt() {
        return usedAt;
    }

    public User getUsedBy() {
        return usedBy;
    }

    public Instant getRevokedAt() {
        return revokedAt;
    }

    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public void markUsed(User user, Instant at) {
        this.usedBy = user;
        this.usedAt = at;
    }
}
