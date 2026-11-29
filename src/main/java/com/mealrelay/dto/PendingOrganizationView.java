package com.mealrelay.dto;

import java.time.Instant;

/** One row of the admin verification queue. Contact details are shown to admins only. */
public record PendingOrganizationView(Long id, String name, String addressLine, String city,
                                      Instant registeredAt, String contactName, String contactEmail) {
}
