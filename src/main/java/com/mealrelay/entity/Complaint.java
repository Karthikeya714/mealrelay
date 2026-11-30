package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** A problem raised by someone who took part in a donation, reviewed by an administrator. */
@Entity
@Table(name = "complaints")
public class Complaint extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reporter_user_id", nullable = false, updatable = false)
    private User reporter;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "donation_id", nullable = false, updatable = false)
    private FoodDonation donation;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30, updatable = false)
    private ComplaintCategory category;

    @NotBlank
    @Size(max = 1000)
    @Column(nullable = false, length = 1000, updatable = false)
    private String description;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ComplaintStatus status = ComplaintStatus.OPEN;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reviewed_by_user_id")
    private User reviewedBy;

    @Column(name = "reviewed_at")
    private Instant reviewedAt;

    @Size(max = 1000)
    @Column(name = "resolution_note", length = 1000)
    private String resolutionNote;

    protected Complaint() {
    }

    public Complaint(User reporter, FoodDonation donation, ComplaintCategory category, String description) {
        this.reporter = reporter;
        this.donation = donation;
        this.category = category;
        this.description = description;
    }

    public User getReporter() {
        return reporter;
    }

    public FoodDonation getDonation() {
        return donation;
    }

    public ComplaintCategory getCategory() {
        return category;
    }

    public String getDescription() {
        return description;
    }

    public ComplaintStatus getStatus() {
        return status;
    }

    public User getReviewedBy() {
        return reviewedBy;
    }

    public Instant getReviewedAt() {
        return reviewedAt;
    }

    public String getResolutionNote() {
        return resolutionNote;
    }

    /** Raw state change. Which moves are allowed, and who may make them, is decided by {@code ComplaintService}. */
    public void review(ComplaintStatus newStatus, User admin, Instant at, String note) {
        this.status = newStatus;
        this.reviewedBy = admin;
        this.reviewedAt = at;
        this.resolutionNote = note;
    }
}
