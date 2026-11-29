package com.mealrelay.service;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.exception.InvalidDonationStateException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * The single source of truth for donation lifecycle rules.
 *
 * <pre>
 * DRAFT      -> AVAILABLE, CANCELLED
 * AVAILABLE  -> RESERVED, CANCELLED, EXPIRED, REJECTED
 * RESERVED   -> AVAILABLE (reservation released), PICKED_UP, EXPIRED
 * PICKED_UP  -> COMPLETED (delivery confirmed), EXPIRED (collected but could not be delivered)
 * COMPLETED, EXPIRED, CANCELLED, REJECTED -> (final)
 * </pre>
 *
 * Donors publish and cancel (Phase 3), reservations move AVAILABLE to RESERVED and back (Phase 5), and the pickup
 * workflow moves RESERVED to PICKED_UP to COMPLETED (Phase 6). Scheduled expiry (Phase 7) reuses this class.
 * A reserved donation cannot be cancelled directly: the reservation must be released first.
 */
public final class DonationTransitions {

    private static final Map<DonationStatus, Set<DonationStatus>> ALLOWED = new EnumMap<>(DonationStatus.class);

    static {
        ALLOWED.put(DonationStatus.DRAFT, EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.CANCELLED));
        ALLOWED.put(DonationStatus.AVAILABLE, EnumSet.of(DonationStatus.RESERVED, DonationStatus.CANCELLED,
                DonationStatus.EXPIRED, DonationStatus.REJECTED));
        ALLOWED.put(DonationStatus.RESERVED, EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.PICKED_UP,
                DonationStatus.EXPIRED));
        // EXPIRED here means the food was collected but could not be delivered (a failed delivery).
        ALLOWED.put(DonationStatus.PICKED_UP, EnumSet.of(DonationStatus.COMPLETED, DonationStatus.EXPIRED));
        for (DonationStatus finalState : new DonationStatus[]{DonationStatus.COMPLETED, DonationStatus.EXPIRED,
                DonationStatus.CANCELLED, DonationStatus.REJECTED}) {
            ALLOWED.put(finalState, EnumSet.noneOf(DonationStatus.class));
        }
    }

    private DonationTransitions() {
    }

    public static boolean isAllowed(DonationStatus from, DonationStatus to) {
        return ALLOWED.get(from).contains(to);
    }

    /** @throws InvalidDonationStateException if the move is not allowed */
    public static void require(DonationStatus from, DonationStatus to) {
        if (!isAllowed(from, to)) {
            throw new InvalidDonationStateException(
                    "A " + from.getLabel().toLowerCase() + " donation cannot become " + to.getLabel().toLowerCase());
        }
    }

    /**
     * The donor's details may be edited only while nobody depends on them. Once a donation is
     * reserved or handed over, recipients and volunteers rely on the listed quantity, place and time.
     */
    public static boolean isEditable(DonationStatus status) {
        return status == DonationStatus.DRAFT || status == DonationStatus.AVAILABLE;
    }
}
