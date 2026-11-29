package com.mealrelay.dto;

import com.mealrelay.entity.FoodCategory;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.Set;

/**
 * What a recipient can edit about how its organization is matched with donations. It has no
 * verification status, organization id or name, so those cannot be changed through this form.
 */
public class RecipientProfileForm {

    @DecimalMin(value = "-90", message = "Latitude must be between -90 and 90")
    @DecimalMax(value = "90", message = "Latitude must be between -90 and 90")
    @Digits(integer = 3, fraction = 6, message = "Latitude can have at most 6 decimal places")
    private BigDecimal latitude;

    @DecimalMin(value = "-180", message = "Longitude must be between -180 and 180")
    @DecimalMax(value = "180", message = "Longitude must be between -180 and 180")
    @Digits(integer = 3, fraction = 6, message = "Longitude can have at most 6 decimal places")
    private BigDecimal longitude;

    @Min(value = 1, message = "Travel limit must be between 1 and 500 km")
    @Max(value = 500, message = "Travel limit must be between 1 and 500 km")
    private Integer maxTravelKm;

    private boolean hasRefrigeration;

    private boolean hasFreezer;

    private Set<FoodCategory> preferredCategories = EnumSet.noneOf(FoodCategory.class);

    @Size(max = 30, message = "Phone number can have at most 30 characters")
    @Pattern(regexp = "[0-9+()\\-\\s]*", message = "Phone number can contain only digits, spaces, + - and brackets")
    private String contactPhone;

    public BigDecimal getLatitude() {
        return latitude;
    }

    public void setLatitude(BigDecimal latitude) {
        this.latitude = latitude;
    }

    public BigDecimal getLongitude() {
        return longitude;
    }

    public void setLongitude(BigDecimal longitude) {
        this.longitude = longitude;
    }

    public Integer getMaxTravelKm() {
        return maxTravelKm;
    }

    public void setMaxTravelKm(Integer maxTravelKm) {
        this.maxTravelKm = maxTravelKm;
    }

    public boolean isHasRefrigeration() {
        return hasRefrigeration;
    }

    public void setHasRefrigeration(boolean hasRefrigeration) {
        this.hasRefrigeration = hasRefrigeration;
    }

    public boolean isHasFreezer() {
        return hasFreezer;
    }

    public void setHasFreezer(boolean hasFreezer) {
        this.hasFreezer = hasFreezer;
    }

    public Set<FoodCategory> getPreferredCategories() {
        return preferredCategories;
    }

    public void setPreferredCategories(Set<FoodCategory> preferredCategories) {
        this.preferredCategories = preferredCategories == null
                ? EnumSet.noneOf(FoodCategory.class)
                : preferredCategories;
    }

    public String getContactPhone() {
        return contactPhone;
    }

    public void setContactPhone(String contactPhone) {
        this.contactPhone = contactPhone;
    }
}
