package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.DonationForm;
import com.mealrelay.dto.DonationSearchCriteria;
import com.mealrelay.dto.DonationView;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.DonationValidationException;
import com.mealrelay.exception.InvalidDonationStateException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.DonationSpecifications;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.service.geo.Geocoder;
import com.mealrelay.service.matching.Coordinates;
import jakarta.validation.Validator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Donor-side management of food listings: create, edit, publish, cancel, list.
 *
 * <p>Rules enforced here (never in controllers or templates):
 * <ul>
 *   <li>Only a DONOR creates listings. Only the owning donor or an ADMIN modifies or reads one;
 *       anybody else gets {@link AccessDeniedException}.</li>
 *   <li>The acting user is re-read from the database and must be enabled.</li>
 *   <li>Edits are allowed only in DRAFT or AVAILABLE; status moves follow {@link DonationTransitions}.</li>
 *   <li>Input is validated here, including money-free business rules such as "deadline in the future".</li>
 * </ul>
 * Concurrent changes to one row are caught by the optimistic-lock version on the entity.
 */
@Service
public class DonationService {

    private static final Logger log = LoggerFactory.getLogger(DonationService.class);

    /** Allowed clock difference between the donor's device and the server when entering "prepared at". */
    private static final Duration PREPARED_AT_TOLERANCE = Duration.ofMinutes(5);

    private final FoodDonationRepository donations;
    private final UserRepository users;
    private final AuditLogRepository auditLogs;
    private final Validator validator;
    private final Clock clock;
    private final ZoneId zone;
    private final Geocoder geocoder;

    public DonationService(FoodDonationRepository donations, UserRepository users, AuditLogRepository auditLogs,
                           Validator validator, Clock clock, AppProperties properties, Geocoder geocoder) {
        this.geocoder = geocoder;
        this.donations = donations;
        this.users = users;
        this.auditLogs = auditLogs;
        this.validator = validator;
        this.clock = clock;
        this.zone = properties.timeZone();
    }

    // ---------- commands ----------

    /** Saves a new listing as a DRAFT owned by the acting donor. */
    @PreAuthorize("hasRole('DONOR')")
    @Transactional
    public DonationView create(Long actorId, DonationForm form) {
        User actor = requireActiveUser(actorId);
        if (actor.getRole() != Role.DONOR) {
            throw new AccessDeniedException("Only donors can create donations");
        }
        Instant now = clock.instant();
        throwIfInvalid(validateForm(form, now));

        FoodDonation donation = new FoodDonation(actor, form.getTitle().trim(), form.getFoodCategory(),
                form.getQuantity(), form.getUnit(), toInstant(form.getPreparedAt()), form.getStorageRequirement(),
                form.getPickupAddressLine().trim(), form.getPickupCity().trim(), toInstant(form.getPickupDeadline()));
        donation.setDonorOrganization(actor.getOrganization());
        applyDetails(donation, form);
        if (!applyDeviceLocation(donation, form)) {
            locate(donation, true);
        }
        donations.saveAndFlush(donation);

        audit(actor, "DONATION_CREATED", donation, "status=DRAFT");
        log.info("User id={} created donation id={}", actor.getId(), donation.getId());
        return toView(donation, now);
    }

    /** Changes a listing's details. Allowed only while it is a DRAFT or still AVAILABLE. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional
    public DonationView update(Long actorId, Long donationId, DonationForm form) {
        User actor = requireActiveUser(actorId);
        FoodDonation donation = loadAuthorized(actor, donationId);
        requireEditable(donation);
        Instant now = clock.instant();
        throwIfInvalid(validateForm(form, now));

        donation.setTitle(form.getTitle().trim());
        donation.setFoodCategory(form.getFoodCategory());
        donation.setQuantity(form.getQuantity());
        donation.setUnit(form.getUnit());
        donation.setPreparedAt(toInstant(form.getPreparedAt()));
        donation.setStorageRequirement(form.getStorageRequirement());
        String oldAddress = addressKey(donation);
        donation.setPickupAddressLine(form.getPickupAddressLine().trim());
        donation.setPickupCity(form.getPickupCity().trim());
        donation.setPickupDeadline(toInstant(form.getPickupDeadline()));
        applyDetails(donation, form);
        if (!applyDeviceLocation(donation, form)) {
            locate(donation, !oldAddress.equals(addressKey(donation)));
        }
        donations.saveAndFlush(donation);

        audit(actor, "DONATION_UPDATED", donation, "status=" + donation.getStatus());
        return toView(donation, now);
    }

    /** DRAFT to AVAILABLE. A listing must carry handling and allergen details and a future deadline. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional
    public DonationView publish(Long actorId, Long donationId) {
        User actor = requireActiveUser(actorId);
        FoodDonation donation = loadAuthorized(actor, donationId);
        // The transition table also allows RESERVED -> AVAILABLE (releasing a reservation), which is
        // not publishing. Publishing means DRAFT only, so a reserved donation can never be "published".
        if (donation.getStatus() != DonationStatus.DRAFT) {
            throw new InvalidDonationStateException("Only a draft donation can be published");
        }
        DonationTransitions.require(DonationStatus.DRAFT, DonationStatus.AVAILABLE);
        Instant now = clock.instant();
        throwIfInvalid(validateForPublish(donation, now));

        donation.setStatus(DonationStatus.AVAILABLE);
        donations.saveAndFlush(donation);

        audit(actor, "DONATION_PUBLISHED", donation, "DRAFT -> AVAILABLE");
        log.info("User id={} published donation id={}", actor.getId(), donation.getId());
        return toView(donation, now);
    }

    /** DRAFT or AVAILABLE to CANCELLED. A reserved or handed-over donation cannot be cancelled here. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional
    public DonationView cancel(Long actorId, Long donationId) {
        User actor = requireActiveUser(actorId);
        FoodDonation donation = loadAuthorized(actor, donationId);
        DonationStatus before = donation.getStatus();
        if (before == DonationStatus.RESERVED) {
            throw new InvalidDonationStateException(
                    "This donation is reserved. Release the reservation first, then cancel the donation.");
        }
        DonationTransitions.require(before, DonationStatus.CANCELLED);

        donation.setStatus(DonationStatus.CANCELLED);
        donations.saveAndFlush(donation);

        audit(actor, "DONATION_CANCELLED", donation, before + " -> CANCELLED");
        log.info("User id={} cancelled donation id={}", actor.getId(), donation.getId());
        return toView(donation, clock.instant());
    }

    // ---------- queries ----------

    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public DonationView get(Long actorId, Long donationId) {
        FoodDonation donation = loadAuthorized(requireActiveUser(actorId), donationId);
        return toView(donation, clock.instant());
    }

    /** The form pre-filled for editing. Fails with a state error if the listing can no longer be edited. */
    @PreAuthorize("hasAnyRole('DONOR','ADMIN')")
    @Transactional(readOnly = true)
    public DonationForm getForEdit(Long actorId, Long donationId) {
        FoodDonation donation = loadAuthorized(requireActiveUser(actorId), donationId);
        requireEditable(donation);
        return toForm(donation);
    }

    /** The acting donor's own listings, filtered, sorted and paged. */
    @PreAuthorize("hasRole('DONOR')")
    @Transactional(readOnly = true)
    public Page<DonationView> listOwn(Long donorId, DonationSearchCriteria criteria) {
        User actor = requireActiveUser(donorId);
        if (actor.getRole() != Role.DONOR) {
            throw new AccessDeniedException("Only donors have donation lists");
        }
        // allOf skips the null specifications that stand for "no filter".
        Specification<FoodDonation> spec = Specification.allOf(DonationSpecifications.ownedBy(donorId),
                DonationSpecifications.hasStatus(criteria.status()),
                DonationSpecifications.hasCategory(criteria.foodCategory()),
                DonationSpecifications.titleContains(criteria.text()));
        Sort.Direction direction = criteria.descending() ? Sort.Direction.DESC : Sort.Direction.ASC;
        // The id tie-breaker keeps page boundaries stable when many rows share a value.
        Sort sort = Sort.by(direction, criteria.sort().getProperty()).and(Sort.by(Sort.Direction.DESC, "id"));
        Instant now = clock.instant();
        return donations.findAll(spec, PageRequest.of(criteria.page(), criteria.size(), sort))
                .map(d -> toView(d, now));
    }

    /** Number of the donor's listings in every status (zero where there are none). */
    @PreAuthorize("hasRole('DONOR')")
    @Transactional(readOnly = true)
    public Map<DonationStatus, Long> statusCounts(Long donorId) {
        User actor = requireActiveUser(donorId);
        if (actor.getRole() != Role.DONOR) {
            throw new AccessDeniedException("Only donors have donation lists");
        }
        Map<DonationStatus, Long> counts = new EnumMap<>(DonationStatus.class);
        for (DonationStatus status : DonationStatus.values()) {
            counts.put(status, 0L);
        }
        for (Object[] row : donations.countByStatusForDonor(donorId)) {
            counts.put((DonationStatus) row[0], (Long) row[1]);
        }
        return counts;
    }

    // ---------- authorization ----------

    private User requireActiveUser(Long userId) {
        return users.findById(userId)
                .filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
    }

    /** Owner or ADMIN only. Everyone else (other donors, recipients, volunteers) is denied. */
    private FoodDonation loadAuthorized(User actor, Long donationId) {
        FoodDonation donation = donations.findById(donationId)
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        boolean isOwner = actor.getRole() == Role.DONOR && donation.getDonor().getId().equals(actor.getId());
        if (!isOwner && actor.getRole() != Role.ADMIN) {
            throw new AccessDeniedException("You may not access this donation");
        }
        return donation;
    }

    private static void requireEditable(FoodDonation donation) {
        if (!DonationTransitions.isEditable(donation.getStatus())) {
            throw new InvalidDonationStateException("A " + donation.getStatus().getLabel().toLowerCase()
                    + " donation can no longer be edited");
        }
    }

    // ---------- validation ----------

    private Map<String, String> validateForm(DonationForm form, Instant now) {
        Map<String, String> errors = new LinkedHashMap<>();
        validator.validate(form).forEach(v -> errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));

        Instant prepared = form.getPreparedAt() == null ? null : toInstant(form.getPreparedAt());
        Instant deadline = form.getPickupDeadline() == null ? null : toInstant(form.getPickupDeadline());
        if (prepared != null && prepared.isAfter(now.plus(PREPARED_AT_TOLERANCE))) {
            errors.putIfAbsent("preparedAt", "Preparation time cannot be in the future");
        }
        if (deadline != null) {
            if (!deadline.isAfter(now)) {
                errors.putIfAbsent("pickupDeadline", "Pickup deadline must be in the future");
            } else if (prepared != null && !deadline.isAfter(prepared)) {
                errors.putIfAbsent("pickupDeadline", "Pickup deadline must be after the preparation time");
            }
        }
        // a device position is both coordinates or neither, and (0, 0) is what a failed reading looks like
        if ((form.getDeviceLatitude() == null) != (form.getDeviceLongitude() == null)) {
            errors.putIfAbsent(form.getDeviceLatitude() == null ? "deviceLatitude" : "deviceLongitude",
                    "The location is incomplete. Press \"Use my current location\" again, or clear it.");
        } else if (form.getDeviceLatitude() != null && form.getDeviceLatitude().signum() == 0
                && form.getDeviceLongitude().signum() == 0) {
            errors.putIfAbsent("deviceLatitude", "That location does not look right. Press \"Use my current location\" again.");
        }
        return errors;
    }

    /** Extra rules for going live: a donor must have given safety details, and the deadline must still be ahead. */
    private Map<String, String> validateForPublish(FoodDonation donation, Instant now) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (isBlank(donation.getHandlingNotes())) {
            errors.put("handlingNotes", "Add handling notes (for example how the food was kept) before publishing");
        }
        if (isBlank(donation.getAllergenInfo())) {
            errors.put("allergenInfo", "Add allergen information before publishing (write \"None\" if there are none)");
        }
        if (!donation.getPickupDeadline().isAfter(now)) {
            errors.put("pickupDeadline", "Pickup deadline must be in the future");
        }
        return errors;
    }

    private static void throwIfInvalid(Map<String, String> errors) {
        if (!errors.isEmpty()) {
            throw new DonationValidationException(errors);
        }
    }

    // ---------- mapping ----------

    private void applyDetails(FoodDonation donation, DonationForm form) {
        donation.setDescription(blankToNull(form.getDescription()));
        donation.setHandlingNotes(blankToNull(form.getHandlingNotes()));
        donation.setAllergenInfo(blankToNull(form.getAllergenInfo()));
        donation.setPickupPostalCode(blankToNull(form.getPickupPostalCode()));
    }

    /**
     * Uses the position the donor's own device reported (they pressed "Use my current location" and allowed it).
     * It is the donor's own pickup place, so it replaces the address lookup. The position is rounded to the 6
     * decimal places the database stores (about 10 cm).
     *
     * @return true if the form carried a device position and it was applied
     */
    private static boolean applyDeviceLocation(FoodDonation donation, DonationForm form) {
        if (form.getDeviceLatitude() == null || form.getDeviceLongitude() == null) {
            return false;
        }
        donation.setPickupCoordinates(form.getDeviceLatitude().setScale(6, java.math.RoundingMode.HALF_UP),
                form.getDeviceLongitude().setScale(6, java.math.RoundingMode.HALF_UP));
        return true;
    }

    private static String addressKey(FoodDonation d) {
        return d.getPickupAddressLine() + "|" + d.getPickupCity() + "|" + d.getPickupPostalCode();
    }

    /**
     * Works out the map position of the pickup address. The coordinates are never typed in. They are looked up
     * again only when the address changed or the last lookup found nothing; if no position is found the donation
     * is still saved, it just has no distance.
     */
    private void locate(FoodDonation donation, boolean addressChanged) {
        if (!addressChanged && donation.getPickupLatitude() != null) {
            return;
        }
        Optional<Coordinates> point = geocoder.locate(donation.getPickupAddressLine(), donation.getPickupCity(),
                donation.getPickupPostalCode());
        if (point.isPresent()) {
            donation.setPickupCoordinates(point.get().latitudeDecimal(), point.get().longitudeDecimal());
        } else {
            donation.setPickupCoordinates(null, null);
        }
    }

    private DonationForm toForm(FoodDonation d) {
        DonationForm form = new DonationForm();
        form.setTitle(d.getTitle());
        form.setDescription(d.getDescription());
        form.setFoodCategory(d.getFoodCategory());
        form.setQuantity(d.getQuantity());
        form.setUnit(d.getUnit());
        form.setPreparedAt(toLocal(d.getPreparedAt()));
        form.setStorageRequirement(d.getStorageRequirement());
        form.setHandlingNotes(d.getHandlingNotes());
        form.setAllergenInfo(d.getAllergenInfo());
        form.setPickupAddressLine(d.getPickupAddressLine());
        form.setPickupCity(d.getPickupCity());
        form.setPickupPostalCode(d.getPickupPostalCode());
        form.setPickupDeadline(toLocal(d.getPickupDeadline()));
        return form;
    }

    private DonationView toView(FoodDonation d, Instant now) {
        DonationStatus status = d.getStatus();
        boolean stillOpen = status == DonationStatus.DRAFT || status == DonationStatus.AVAILABLE
                || status == DonationStatus.RESERVED;
        return new DonationView(d.getId(), d.getTitle(), d.getDescription(), d.getFoodCategory(), d.getQuantity(),
                d.getUnit(), toLocal(d.getPreparedAt()), d.getStorageRequirement(), d.getHandlingNotes(),
                d.getAllergenInfo(), d.getPickupAddressLine(), d.getPickupCity(), d.getPickupPostalCode(),
                d.getPickupLatitude(), d.getPickupLongitude(), toLocal(d.getPickupDeadline()), status,
                toLocal(d.getCreatedAt()),
                DonationTransitions.isEditable(status),
                status == DonationStatus.DRAFT,
                DonationTransitions.isAllowed(status, DonationStatus.CANCELLED),
                stillOpen && !d.getPickupDeadline().isAfter(now));
    }

    private Instant toInstant(LocalDateTime local) {
        return local.atZone(zone).toInstant();
    }

    private LocalDateTime toLocal(Instant instant) {
        return LocalDateTime.ofInstant(instant, zone).truncatedTo(ChronoUnit.MINUTES);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private void audit(User actor, String action, FoodDonation donation, String details) {
        auditLogs.save(new AuditLog(actor, action, "FoodDonation", donation.getId(), details));
    }
}
