package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.StorageRequirement;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * Donor input for creating or editing a listing. It has no status, owner or id, so a crafted
 * request cannot set them. Times are local date-times in the application time zone.
 */
public class DonationForm {

    @NotBlank(message = "Please enter a title")
    @Size(max = 150, message = "Title must be at most 150 characters")
    private String title;

    @Size(max = 1000, message = "Description must be at most 1000 characters")
    private String description;

    @NotNull(message = "Please choose a food category")
    private FoodCategory foodCategory;

    @NotNull(message = "Please enter the quantity")
    @DecimalMin(value = "0", inclusive = false, message = "Quantity must be greater than zero")
    @Digits(integer = 9, fraction = 3, message = "Quantity can have at most 9 digits and 3 decimal places")
    private BigDecimal quantity;

    @NotNull(message = "Please choose a unit")
    private QuantityUnit unit;

    @NotNull(message = "Please enter when the food was prepared")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime preparedAt;

    @NotNull(message = "Please choose how the food must be stored")
    private StorageRequirement storageRequirement;

    @Size(max = 1000, message = "Handling notes must be at most 1000 characters")
    private String handlingNotes;

    @Size(max = 500, message = "Allergen information must be at most 500 characters")
    private String allergenInfo;

    @NotBlank(message = "Please enter the pickup address")
    @Size(max = 200, message = "Address must be at most 200 characters")
    private String pickupAddressLine;

    @NotBlank(message = "Please enter the pickup city")
    @Size(max = 100, message = "City must be at most 100 characters")
    private String pickupCity;

    @Size(max = 20, message = "Postal code must be at most 20 characters")
    private String pickupPostalCode;

    /**
     * The donor's position as reported by the browser after the donor pressed "Use my current location" and
     * allowed it. Both or neither. They are never pre-filled when editing: a stored position is kept as it is, and
     * a changed address without a fresh capture is looked up from the address instead.
     */
    @DecimalMin(value = "-90", message = "Latitude must be between -90 and 90")
    @DecimalMax(value = "90", message = "Latitude must be between -90 and 90")
    @Digits(integer = 3, fraction = 6, message = "Latitude can have at most 6 decimal places")
    private BigDecimal deviceLatitude;

    @DecimalMin(value = "-180", message = "Longitude must be between -180 and 180")
    @DecimalMax(value = "180", message = "Longitude must be between -180 and 180")
    @Digits(integer = 3, fraction = 6, message = "Longitude can have at most 6 decimal places")
    private BigDecimal deviceLongitude;


    @NotNull(message = "Please enter the latest safe pickup time")
    @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
    private LocalDateTime pickupDeadline;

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

    public LocalDateTime getPreparedAt() {
        return preparedAt;
    }

    public void setPreparedAt(LocalDateTime preparedAt) {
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

    public BigDecimal getDeviceLatitude() {
        return deviceLatitude;
    }

    public void setDeviceLatitude(BigDecimal deviceLatitude) {
        this.deviceLatitude = deviceLatitude;
    }

    public BigDecimal getDeviceLongitude() {
        return deviceLongitude;
    }

    public void setDeviceLongitude(BigDecimal deviceLongitude) {
        this.deviceLongitude = deviceLongitude;
    }

    public String getPickupPostalCode() {
        return pickupPostalCode;
    }

    public void setPickupPostalCode(String pickupPostalCode) {
        this.pickupPostalCode = pickupPostalCode;
    }


    public LocalDateTime getPickupDeadline() {
        return pickupDeadline;
    }

    public void setPickupDeadline(LocalDateTime pickupDeadline) {
        this.pickupDeadline = pickupDeadline;
    }
}
