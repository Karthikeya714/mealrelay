package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import org.hibernate.annotations.CreationTimestamp;

/**
 * A recipient organization's claim on one donation. Closed reservations (cancelled, expired,
 * fulfilled) are kept as history; the database allows only one ACTIVE reservation per donation.
 */
@Entity
@Table(name = "donation_reservations")
public class DonationReservation extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "donation_id", nullable = false)
    private FoodDonation donation;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_organization_id", nullable = false)
    private Organization recipientOrganization;

    /** The authenticated user who made the reservation. */
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reserved_by_user_id", nullable = false)
    private User reservedBy;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReservationStatus status = ReservationStatus.ACTIVE;

    @CreationTimestamp
    @Column(name = "reserved_at", nullable = false, updatable = false)
    private Instant reservedAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by_user_id")
    private User closedBy;

    @Size(max = 500)
    @Column(name = "close_reason", length = 500)
    private String closeReason;

    protected DonationReservation() {
    }

    public DonationReservation(FoodDonation donation, Organization recipientOrganization, User reservedBy) {
        this.donation = donation;
        this.recipientOrganization = recipientOrganization;
        this.reservedBy = reservedBy;
    }

    public FoodDonation getDonation() {
        return donation;
    }

    public Organization getRecipientOrganization() {
        return recipientOrganization;
    }

    public User getReservedBy() {
        return reservedBy;
    }

    public ReservationStatus getStatus() {
        return status;
    }

    public Instant getReservedAt() {
        return reservedAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public User getClosedBy() {
        return closedBy;
    }

    public String getCloseReason() {
        return closeReason;
    }

    /** Closes the reservation with a final status. Business rules for who may do this arrive in Phase 5. */
    public void close(ReservationStatus finalStatus, User actor, Instant at, String reason) {
        this.status = finalStatus;
        this.closedBy = actor;
        this.closedAt = at;
        this.closeReason = reason;
    }
}
