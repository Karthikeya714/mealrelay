package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * A surplus-food listing. Quantity uses BigDecimal (NUMERIC(12,3)) for exact arithmetic.
 * Only the data model lives here; status transition rules are added in Phase 3.
 */
@Entity
@Table(name = "food_donations")
public class FoodDonation extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "donor_user_id", nullable = false)
    private User donor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "donor_organization_id")
    private Organization donorOrganization;

    @NotBlank
    @Size(max = 150)
    @Column(nullable = false, length = 150)
    private String title;

    @Size(max = 1000)
    @Column(length = 1000)
    private String description;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "food_category", nullable = false, length = 30)
    private FoodCategory foodCategory;

    @NotNull
    @Positive
    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private QuantityUnit unit;

    @NotNull
    @Column(name = "prepared_at", nullable = false)
    private Instant preparedAt;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "storage_requirement", nullable = false, length = 20)
    private StorageRequirement storageRequirement;

    /** Donor-provided handling details; essential for food safety. */
    @Size(max = 1000)
    @Column(name = "handling_notes", length = 1000)
    private String handlingNotes;

    @Size(max = 500)
    @Column(name = "allergen_info", length = 500)
    private String allergenInfo;

    @NotBlank
    @Size(max = 200)
    @Column(name = "pickup_address_line", nullable = false, length = 200)
    private String pickupAddressLine;

    @NotBlank
    @Size(max = 100)
    @Column(name = "pickup_city", nullable = false, length = 100)
    private String pickupCity;

    @Size(max = 20)
    @Column(name = "pickup_postal_code", length = 20)
    private String pickupPostalCode;

    @DecimalMin("-90")
    @DecimalMax("90")
    @Column(name = "pickup_latitude", precision = 9, scale = 6)
    private BigDecimal pickupLatitude;

    @DecimalMin("-180")
    @DecimalMax("180")
    @Column(name = "pickup_longitude", precision = 9, scale = 6)
    private BigDecimal pickupLongitude;

    /** Latest time at which the food may still be collected safely. */
    @NotNull
    @Column(name = "pickup_deadline", nullable = false)
    private Instant pickupDeadline;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DonationStatus status = DonationStatus.DRAFT;

    @Size(max = 500)
    @Column(name = "rejection_reason", length = 500)
    private String rejectionReason;

    protected FoodDonation() {
    }

    public FoodDonation(User donor, String title, FoodCategory foodCategory, BigDecimal quantity,
                        QuantityUnit unit, Instant preparedAt, StorageRequirement storageRequirement,
                        String pickupAddressLine, String pickupCity, Instant pickupDeadline) {
        this.donor = donor;
        this.title = title;
        this.foodCategory = foodCategory;
        this.quantity = quantity;
        this.unit = unit;
        this.preparedAt = preparedAt;
        this.storageRequirement = storageRequirement;
        this.pickupAddressLine = pickupAddressLine;
        this.pickupCity = pickupCity;
        this.pickupDeadline = pickupDeadline;
    }

    public User getDonor() {
        return donor;
    }

    public Organization getDonorOrganization() {
        return donorOrganization;
    }

    public void setDonorOrganization(Organization donorOrganization) {
        this.donorOrganization = donorOrganization;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public FoodCategory getFoodCategory() {
        return foodCategory;
    }

    public void setFoodCategory(FoodCategory foodCategory) {
        this.foodCategory = foodCategory;
    }

    public BigDecimal getQuantity() {
        return quantity;
    }

    public void setQuantity(BigDecimal quantity) {
        this.quantity = quantity;
    }

    public QuantityUnit getUnit() {
        return unit;
    }

    public void setUnit(QuantityUnit unit) {
        this.unit = unit;
    }

    public Instant getPreparedAt() {
        return preparedAt;
    }

    public void setPreparedAt(Instant preparedAt) {
        this.preparedAt = preparedAt;
    }

    public StorageRequirement getStorageRequirement() {
        return storageRequirement;
    }

    public void setStorageRequirement(StorageRequirement storageRequirement) {
        this.storageRequirement = storageRequirement;
    }

    public String getHandlingNotes() {
        return handlingNotes;
    }

    public void setHandlingNotes(String handlingNotes) {
        this.handlingNotes = handlingNotes;
    }

    public String getAllergenInfo() {
        return allergenInfo;
    }

    public void setAllergenInfo(String allergenInfo) {
        this.allergenInfo = allergenInfo;
    }

    public String getPickupAddressLine() {
        return pickupAddressLine;
    }

    public void setPickupAddressLine(String pickupAddressLine) {
        this.pickupAddressLine = pickupAddressLine;
    }

    public String getPickupCity() {
        return pickupCity;
    }

    public void setPickupCity(String pickupCity) {
        this.pickupCity = pickupCity;
    }

    public String getPickupPostalCode() {
        return pickupPostalCode;
    }

    public void setPickupPostalCode(String pickupPostalCode) {
        this.pickupPostalCode = pickupPostalCode;
    }

    public BigDecimal getPickupLatitude() {
        return pickupLatitude;
    }

    public BigDecimal getPickupLongitude() {
        return pickupLongitude;
    }

    public void setPickupCoordinates(BigDecimal latitude, BigDecimal longitude) {
        this.pickupLatitude = latitude;
        this.pickupLongitude = longitude;
    }

    public Instant getPickupDeadline() {
        return pickupDeadline;
    }

    public void setPickupDeadline(Instant pickupDeadline) {
        this.pickupDeadline = pickupDeadline;
    }

    public DonationStatus getStatus() {
        return status;
    }

    /** Raw setter for the persistence layer and tests. Phase 3 adds a service enforcing valid transitions. */
    public void setStatus(DonationStatus status) {
        this.status = status;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public void setRejectionReason(String rejectionReason) {
        this.rejectionReason = rejectionReason;
    }
}
