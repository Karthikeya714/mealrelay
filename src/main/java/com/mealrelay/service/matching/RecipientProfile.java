package com.mealrelay.service.matching;

import com.mealrelay.entity.FoodCategory;
import com.mealrelay.entity.Organization;
import java.util.Set;

/**
 * What matching needs to know about a recipient organization, copied out of the entity so the scoring
 * rules are plain functions that can be tested without a database.
 *
 * @param location          null when the organization has not entered coordinates
 * @param maxTravelKm       null when the organization has not set a limit
 * @param preferredCategories empty means no preference
 */
public record RecipientProfile(Long organizationId, Coordinates location, Integer maxTravelKm,
                               boolean hasRefrigeration, boolean hasFreezer,
                               Set<FoodCategory> preferredCategories) {

    public RecipientProfile {
        preferredCategories = Set.copyOf(preferredCategories);
    }

    public static RecipientProfile from(Organization organization) {
        return new RecipientProfile(organization.getId(),
                Coordinates.ofNullable(organization.getLatitude(), organization.getLongitude()),
                organization.getMaxTravelKm(), organization.isHasRefrigeration(), organization.isHasFreezer(),
                organization.getPreferredCategories());
    }
}
