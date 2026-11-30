package com.mealrelay.dto;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.QuantityUnit;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * The shapes of the impact reports. Quantities are always kept <b>per unit</b> (kilograms, litres, portions,
 * items) and are never added across units, because no conversion between them is documented. A quantity typed by a
 * donor is a <i>listed</i> quantity; only a quantity from a delivery confirmation is a <i>confirmed</i> one.
 */
public final class Analytics {

    private Analytics() {
    }

    /**
     * What to include. A null field means "no restriction". Donations are filtered by the date they were created,
     * deliveries by the date they were confirmed. The three participant ids are set for a person's own history; the
     * three texts are the administrator's free search (a name or email fragment).
     */
    public record Filter(LocalDate from, LocalDate to, DonationStatus status, String city,
                         Long donorId, Long recipientOrganizationId, Long volunteerId,
                         String donorText, String recipientText, String volunteerText, QuantityUnit chartUnit) {

        public static Filter none() {
            return new Filter(null, null, null, null, null, null, null, null, null, null, QuantityUnit.KILOGRAM);
        }

        public Filter withDates(LocalDate newFrom, LocalDate newTo) {
            return new Filter(newFrom, newTo, status, city, donorId, recipientOrganizationId, volunteerId,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        public Filter withStatus(DonationStatus newStatus) {
            return new Filter(from, to, newStatus, city, donorId, recipientOrganizationId, volunteerId,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        public Filter forDonor(Long id) {
            return new Filter(from, to, status, city, id, recipientOrganizationId, volunteerId,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        public Filter forRecipientOrganization(Long id) {
            return new Filter(from, to, status, city, donorId, id, volunteerId,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        public Filter forVolunteer(Long id) {
            return new Filter(from, to, status, city, donorId, recipientOrganizationId, id,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        public Filter withChartUnit(QuantityUnit unit) {
            return new Filter(from, to, status, city, donorId, recipientOrganizationId, volunteerId,
                    donorText, recipientText, volunteerText, unit == null ? QuantityUnit.KILOGRAM : unit);
        }

        public Filter withText(String donor, String recipient, String volunteer) {
            return new Filter(from, to, status, city, donorId, recipientOrganizationId, volunteerId,
                    blankToNull(donor), blankToNull(recipient), blankToNull(volunteer), chartUnit);
        }

        public Filter withCity(String newCity) {
            return new Filter(from, to, status, blankToNull(newCity), donorId, recipientOrganizationId, volunteerId,
                    donorText, recipientText, volunteerText, chartUnit);
        }

        private static String blankToNull(String text) {
            return text == null || text.isBlank() ? null : text.trim();
        }
    }

    /** An amount in one unit. */
    public record UnitQuantity(QuantityUnit unit, BigDecimal quantity) {
    }

    /** Donations currently in one status, with the quantity donors listed for them, per unit. */
    public record StatusRow(DonationStatus status, long donations, List<UnitQuantity> listed) {
    }

    /**
     * Confirmed deliveries. {@code received} is what the receiving organizations confirmed; {@code listedForThese}
     * is what the donors listed for the same donations, so a shortfall is visible. Each donation counts once.
     */
    public record DeliveryTotals(long completedDeliveries, List<UnitQuantity> received, List<UnitQuantity> listedForThese) {
    }

    /** Confirmed received quantity (and number of deliveries) on one day. */
    public record DayPoint(LocalDate day, long deliveries, BigDecimal received) {
    }

    /** What the administrator's dashboard shows. */
    public record AdminDashboard(Filter filter, long donations, List<StatusRow> byStatus,
                                 List<UnitQuantity> listed, List<UnitQuantity> reserved, List<UnitQuantity> collected,
                                 DeliveryTotals delivered, long failedPickupAttempts, long donationsWithFailedPickups,
                                 long pendingOrganizations, long suspendedOrganizations, long suspendedAccounts,
                                 long openComplaints, List<DayPoint> deliveredPerDay) {
    }

    /** One confirmed delivery in a report. */
    public record DeliveryRow(Long confirmationId, LocalDateTime confirmedAt, Long donationId, String donationTitle,
                              QuantityUnit unit, BigDecimal listed, BigDecimal received, String donorName,
                              String recipientName, String volunteerName, String city) {
    }

    /** A person's own history: the same ladder, restricted to what they took part in. */
    public record Activity(Filter filter, long donations, List<StatusRow> byStatus, List<UnitQuantity> listed,
                           List<UnitQuantity> reserved, List<UnitQuantity> collected, DeliveryTotals delivered,
                           long failedPickupAttempts, List<AssignmentCount> pickups) {
    }

    /** Pickup assignments by status (for volunteers). */
    public record AssignmentCount(String status, long count) {
    }
}
