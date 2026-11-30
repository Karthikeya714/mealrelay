package com.mealrelay.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

/** Profile of a donor or recipient organization. Separate from the login identity ({@link User}). */
@Entity
@Table(name = "organizations")
public class Organization extends BaseEntity {

    @NotBlank
    @Size(max = 150)
    @Column(nullable = false, length = 150)
    private String name;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "organization_type", nullable = false, length = 20)
    private OrganizationType organizationType;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "verification_status", nullable = false, length = 20)
    private VerificationStatus verificationStatus = VerificationStatus.PENDING;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "verified_by_user_id")
    private User verifiedBy;

    /** The administrator's reason for the latest rejection or suspension, shown to the organization's users. */
    @Size(max = 500)
    @Column(name = "status_reason", length = 500)
    private String statusReason;

    @NotBlank
    @Size(max = 200)
    @Column(name = "address_line", nullable = false, length = 200)
    private String addressLine;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false, length = 100)
    private String city;

    @Size(max = 20)
    @Column(name = "postal_code", length = 20)
    private String postalCode;

    @DecimalMin("-90")
    @DecimalMax("90")
    @Column(precision = 9, scale = 6)
    private BigDecimal latitude;

    @DecimalMin("-180")
    @DecimalMax("180")
    @Column(precision = 9, scale = 6)
    private BigDecimal longitude;

    /** Organization (not personal) contact number used to arrange pickups. */
    @Size(max = 30)
    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    /** Farthest this recipient will travel for a pickup, in kilometres; null means "use the platform default". */
    @Min(1)
    @Max(500)
    @Column(name = "max_travel_km")
    private Integer maxTravelKm;

    @Column(name = "has_refrigeration", nullable = false)
    private boolean hasRefrigeration;

    @Column(name = "has_freezer", nullable = false)
    private boolean hasFreezer;

    /** Categories this recipient prefers; empty means no preference. */
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "organization_preferred_categories", joinColumns = @JoinColumn(name = "organization_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "food_category", nullable = false, length = 30)
    private Set<FoodCategory> preferredCategories = EnumSet.noneOf(FoodCategory.class);

    protected Organization() {
    }

    public Organization(String name, OrganizationType organizationType, String addressLine, String city) {
        this.name = name;
        this.organizationType = organizationType;
        this.addressLine = addressLine;
        this.city = city;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public OrganizationType getOrganizationType() {
        return organizationType;
    }

    public VerificationStatus getVerificationStatus() {
        return verificationStatus;
    }

    public Instant getVerifiedAt() {
        return verifiedAt;
    }

    public User getVerifiedBy() {
        return verifiedBy;
    }

    /** Records an admin decision. The approval workflow itself arrives in Phase 2. */
    public void markVerification(VerificationStatus status, User admin, Instant at) {
        this.verificationStatus = status;
        this.verifiedBy = admin;
        this.verifiedAt = at;
    }

    /** As {@link #markVerification}, and records why (for a rejection or a suspension) or clears the reason. */
    public void markVerification(VerificationStatus status, User admin, Instant at, String reason) {
        markVerification(status, admin, at);
        this.statusReason = reason;
    }

    public String getStatusReason() {
        return statusReason;
    }

    public String getAddressLine() {
        return addressLine;
    }

    public void setAddressLine(String addressLine) {
        this.addressLine = addressLine;
    }

    public String getCity() {
        return city;
    }

    public void setCity(String city) {
        this.city = city;
    }

    public String getPostalCode() {
        return postalCode;
    }

    public void setPostalCode(String postalCode) {
        this.postalCode = postalCode;
    }

    public BigDecimal getLatitude() {
        return latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public void setCoordinates(BigDecimal latitude, BigDecimal longitude) {
        this.latitude = latitude;
        this.longitude = longitude;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public void setContactPhone(String contactPhone) {
        this.contactPhone = contactPhone;
    }

    public Integer getMaxTravelKm() {
        return maxTravelKm;
    }

    public boolean isHasRefrigeration() {
        return hasRefrigeration;
    }

    public boolean isHasFreezer() {
        return hasFreezer;
    }

    /** A read-only copy, so callers cannot change the stored set without going through the setter. */
    public Set<FoodCategory> getPreferredCategories() {
        return preferredCategories.isEmpty()
                ? EnumSet.noneOf(FoodCategory.class)
                : EnumSet.copyOf(preferredCategories);
    }

    /** Sets what this recipient can store and how far it will travel (recipient matching, Phase 4). */
    public void setMatchingProfile(Integer maxTravelKm, boolean hasRefrigeration, boolean hasFreezer,
                                   Set<FoodCategory> preferredCategories) {
        this.maxTravelKm = maxTravelKm;
        this.hasRefrigeration = hasRefrigeration;
        this.hasFreezer = hasFreezer;
        this.preferredCategories.clear();
        this.preferredCategories.addAll(preferredCategories);
    }
}
