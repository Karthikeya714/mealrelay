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
 * Who collects a reserved donation. A failed or cancelled assignment is kept as history and a new
 * one can be created, so reassignment never erases what happened.
 */
@Entity
@Table(name = "pickup_assignments")
public class PickupAssignment extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reservation_id", nullable = false)
    private DonationReservation reservation;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "transport_mode", nullable = false, length = 20)
    private TransportMode transportMode = TransportMode.VOLUNTEER;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "volunteer_user_id")
    private User volunteer;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AssignmentStatus status = AssignmentStatus.ASSIGNED;

    @CreationTimestamp
    @Column(name = "assigned_at", nullable = false, updatable = false)
    private Instant assignedAt;

    @Column(name = "picked_up_at")
    private Instant pickedUpAt;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "closed_at")
    private Instant closedAt;

    @Size(max = 500)
    @Column(name = "closed_reason", length = 500)
    private String closedReason;

    /** Who cancelled or failed the assignment. Null for a delivered one and for rows made before Phase 6. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "closed_by_user_id")
    private User closedBy;

    protected PickupAssignment() {
    }

    public PickupAssignment(DonationReservation reservation, TransportMode transportMode, User volunteer) {
        this.reservation = reservation;
        this.transportMode = transportMode;
        this.volunteer = volunteer;
    }

    public DonationReservation getReservation() {
        return reservation;
    }

    public TransportMode getTransportMode() {
        return transportMode;
    }

    public User getVolunteer() {
        return volunteer;
    }

    public AssignmentStatus getStatus() {
        return status;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    public Instant getPickedUpAt() {
        return pickedUpAt;
    }

    public Instant getDeliveredAt() {
        return deliveredAt;
    }

    public Instant getClosedAt() {
        return closedAt;
    }

    public String getClosedReason() {
        return closedReason;
    }

    public User getClosedBy() {
        return closedBy;
    }

    /**
     * Raw state changes. The rules about who may make them and from which state live in
     * {@code PickupService} and {@code AssignmentTransitions}, not here.
     */
    public void recordPickedUp(Instant at) {
        this.status = AssignmentStatus.PICKED_UP;
        this.pickedUpAt = at;
    }

    public void recordDelivered(Instant at) {
        this.status = AssignmentStatus.DELIVERED;
        this.deliveredAt = at;
    }

    public void recordClosed(AssignmentStatus finalStatus, Instant at, String reason) {
        this.status = finalStatus;
        this.closedAt = at;
        this.closedReason = reason;
    }

    public void recordClosed(AssignmentStatus finalStatus, Instant at, String reason, User actor) {
        recordClosed(finalStatus, at, reason);
        this.closedBy = actor;
    }
}
