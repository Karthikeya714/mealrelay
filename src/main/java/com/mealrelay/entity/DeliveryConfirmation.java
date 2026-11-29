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
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Record of what was actually delivered. Impact figures (Phase 8) must use the confirmed
 * quantity here, not the quantity originally listed. One row per assignment.
 */
@Entity
@Table(name = "delivery_confirmations")
public class DeliveryConfirmation extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "assignment_id", nullable = false)
    private PickupAssignment assignment;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status = DeliveryStatus.PENDING;

    @Positive
    @Column(name = "delivered_quantity", precision = 12, scale = 3)
    private BigDecimal deliveredQuantity;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "confirmed_by_user_id")
    private User confirmedBy;

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Size(max = 500)
    @Column(length = 500)
    private String notes;

    protected DeliveryConfirmation() {
    }

    public DeliveryConfirmation(PickupAssignment assignment) {
        this.assignment = assignment;
    }

    public PickupAssignment getAssignment() {
        return assignment;
    }

    public DeliveryStatus getStatus() {
        return status;
    }

    public BigDecimal getDeliveredQuantity() {
        return deliveredQuantity;
    }

    public User getConfirmedBy() {
        return confirmedBy;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public void confirm(BigDecimal quantity, User confirmer, Instant at) {
        this.status = DeliveryStatus.CONFIRMED;
        this.deliveredQuantity = quantity;
        this.confirmedBy = confirmer;
        this.confirmedAt = at;
    }
}
