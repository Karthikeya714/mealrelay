package com.mealrelay.service;

import com.mealrelay.config.TrackingProperties;
import com.mealrelay.dto.TrackingView;
import com.mealrelay.dto.TrackingView.EtaSource;
import com.mealrelay.dto.TrackingView.State;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.TransportMode;
import com.mealrelay.entity.User;
import com.mealrelay.exception.InvalidLocationException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.repository.UserRepository;
import com.mealrelay.repository.VolunteerLocationStore;
import com.mealrelay.repository.VolunteerLocationStore.Stored;
import com.mealrelay.service.matching.Coordinates;
import com.mealrelay.service.matching.HaversineDistanceCalculator;
import com.mealrelay.service.routing.RouteEstimator;
import com.mealrelay.service.routing.RouteEstimator.Route;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Live tracking of a volunteer who is carrying food to a recipient organization.
 *
 * <p><b>Who and when.</b> Only the volunteer holding the pickup may share a position, and only while the food is on
 * the way (PICKED_UP). Only people of the receiving organization may see it, and only while the food is on the way;
 * for anyone else the pickup simply "does not exist". Administrators and donors do not see positions.
 *
 * <p><b>What is kept.</b> The latest position only, no history. It is deleted when the delivery is confirmed, fails or
 * is cancelled (in {@link PickupService}), and by {@link #purgeStale()} if a device simply stops sending. Positions
 * are never written to the log.
 *
 * <p><b>Honesty.</b> A position older than {@code liveSeconds} is shown as "last seen" and gets no arrival time. The
 * arrival time is a road estimate (without traffic) from a routing service, or, if that is unavailable, a rough
 * estimate from the straight line; the two are labelled differently.
 */
@Service
public class TrackingService {

    private static final Logger log = LoggerFactory.getLogger(TrackingService.class);
    private static final int MAX_CACHE = 1000;

    /** The result of offering a position. */
    public enum ShareResult { STORED, TOO_SOON, NOT_ALLOWED }

    private record CachedEta(Instant at, int minutes, double distanceKm, EtaSource source) {
    }

    private final PickupAssignmentRepository assignments;
    private final UserRepository users;
    private final VolunteerLocationStore store;
    private final RouteEstimator router;
    private final HaversineDistanceCalculator distance;
    private final TrackingProperties properties;
    private final Clock clock;
    private final Map<Long, CachedEta> etaCache = new ConcurrentHashMap<>();

    public TrackingService(PickupAssignmentRepository assignments, UserRepository users, VolunteerLocationStore store,
                           RouteEstimator router, HaversineDistanceCalculator distance, TrackingProperties properties,
                           Clock clock) {
        this.assignments = assignments;
        this.users = users;
        this.store = store;
        this.router = router;
        this.distance = distance;
        this.properties = properties;
        this.clock = clock;
    }

    // ---------- the volunteer's side ----------

    /**
     * Offers the volunteer's current position. Positions that arrive too soon after the last one are ignored, and
     * nothing is stored unless the assignment is this volunteer's and the food is on the way.
     */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional
    public ShareResult share(Long volunteerId, Long assignmentId, double latitude, double longitude, Double accuracyMeters) {
        requireActive(volunteerId);
        validate(latitude, longitude, accuracyMeters);
        Integer accuracy = accuracyMeters == null ? null : (int) Math.min(Math.round(accuracyMeters), 100_000);
        Coordinates point = new Coordinates(latitude, longitude);
        int stored = store.save(assignmentId, volunteerId, point.latitudeDecimal(), point.longitudeDecimal(), accuracy,
                clock.instant(), properties.minUpdateSeconds());
        if (stored == 1) {
            return ShareResult.STORED;
        }
        boolean mine = assignments.findById(assignmentId)
                .filter(a -> a.getStatus() == AssignmentStatus.PICKED_UP && a.getVolunteer() != null
                        && a.getVolunteer().getId().equals(volunteerId))
                .isPresent();
        return mine ? ShareResult.TOO_SOON : ShareResult.NOT_ALLOWED;
    }

    /** The volunteer stops sharing: the stored position is deleted at once. */
    @PreAuthorize("hasRole('VOLUNTEER')")
    @Transactional
    public void stop(Long volunteerId, Long assignmentId) {
        requireActive(volunteerId);
        boolean mine = assignments.findById(assignmentId)
                .filter(a -> a.getVolunteer() != null && a.getVolunteer().getId().equals(volunteerId)).isPresent();
        if (!mine) {
            throw new ResourceNotFoundException("Pickup not found");
        }
        store.delete(assignmentId);
        etaCache.remove(assignmentId);
    }

    // ---------- the recipient's side ----------

    @PreAuthorize("hasRole('RECIPIENT')")
    @Transactional(readOnly = true)
    public TrackingView track(Long userId, Long assignmentId) {
        User user = requireActive(userId);
        PickupAssignment assignment = assignments.findById(assignmentId)
                .filter(a -> sameOrganization(user, a.getReservation().getRecipientOrganization()))
                .orElseThrow(() -> new ResourceNotFoundException("Pickup not found"));
        Organization destination = assignment.getReservation().getRecipientOrganization();
        String volunteerName = assignment.getVolunteer() == null ? null : assignment.getVolunteer().getDisplayName();
        Coordinates to = Coordinates.ofNullable(destination.getLatitude(), destination.getLongitude());

        if (assignment.getTransportMode() != TransportMode.VOLUNTEER || assignment.getVolunteer() == null) {
            return view(State.NOT_ON_THE_WAY, volunteerName, null, destination, null, "Your organization collects this food itself, so there is nothing to track.");
        }
        if (assignment.getStatus() != AssignmentStatus.PICKED_UP) {
            String message = switch (assignment.getStatus()) {
                case ASSIGNED -> "The volunteer has not collected the food yet. Tracking starts once it is on the way.";
                case DELIVERED -> "This food has been delivered.";
                default -> "This pickup is no longer active.";
            };
            return view(State.NOT_ON_THE_WAY, volunteerName, null, destination, null, message);
        }
        Stored position = store.find(assignmentId).orElse(null);
        if (position == null) {
            return view(State.WAITING_FOR_LOCATION, volunteerName, null, destination, null,
                    "The food is on the way, but the volunteer is not sharing their location. You can still ask them to start sharing.");
        }
        Instant now = clock.instant();
        long age = Math.max(Duration.between(position.updatedAt(), now).getSeconds(), 0);
        if (age > properties.liveSeconds()) {
            return view(State.STALE, volunteerName, position, destination, age,
                    "The volunteer's location was last seen " + describeAge(age) + " ago, so no arrival time is shown.");
        }
        Coordinates from = new Coordinates(position.latitude().doubleValue(), position.longitude().doubleValue());
        CachedEta eta = to == null ? null : eta(assignmentId, from, to, now);
        TrackingView live = view(State.LIVE, volunteerName, position, destination, age, null);
        if (eta == null) {
            return withMessage(live, "Location is live. Arrival time is not available because your organization has no map position.");
        }
        return new TrackingView(State.LIVE, live.volunteerName(), live.latitude(), live.longitude(), live.accuracyMeters(), age,
                live.destinationLatitude(), live.destinationLongitude(), live.destinationName(), eta.minutes(),
                round1(eta.distanceKm()), eta.source(),
                eta.source() == EtaSource.ROAD
                        ? "Road estimate without traffic. It can be wrong."
                        : "Rough estimate from the straight-line distance (the routing service could not be reached). It can be wrong.");
    }

    // ---------- cleanup ----------

    /** Deletes positions nobody has updated for the retention time (a device that stopped sending). Returns how many. */
    @Transactional
    public int purgeStale() {
        int removed = store.deleteOlderThan(clock.instant().minus(Duration.ofMinutes(properties.retentionMinutes())));
        if (removed > 0) {
            log.info("Removed {} stale volunteer position(s)", removed);
        }
        return removed;
    }

    // ---------- helpers ----------

    private CachedEta eta(Long assignmentId, Coordinates from, Coordinates to, Instant now) {
        CachedEta cached = etaCache.get(assignmentId);
        if (cached != null && Duration.between(cached.at(), now).getSeconds() < properties.etaCacheSeconds()) {
            return cached;
        }
        if (etaCache.size() > MAX_CACHE) {
            etaCache.entrySet().removeIf(e -> Duration.between(e.getValue().at(), now).toMinutes() > 10);
        }
        CachedEta fresh = router.route(from, to)
                .map(r -> toEta(r, now, EtaSource.ROAD))
                .orElseGet(() -> rough(from, to, now));
        if (fresh != null) {
            etaCache.put(assignmentId, fresh);
        }
        return fresh;
    }

    private CachedEta rough(Coordinates from, Coordinates to, Instant now) {
        return distance.distanceKm(from, to).stream().mapToObj(straight -> {
            double km = straight * properties.detourFactor();
            return toEta(new Route(km, km / properties.fallbackSpeedKmh() * 3600.0), now, EtaSource.ROUGH);
        }).findFirst().orElse(null);
    }

    private static CachedEta toEta(Route route, Instant now, EtaSource source) {
        return new CachedEta(now, (int) Math.max(1, Math.ceil(route.durationSeconds() / 60.0)), route.distanceKm(), source);
    }

    private static TrackingView view(State state, String volunteer, Stored position, Organization destination, Long age,
                                     String message) {
        return new TrackingView(state, volunteer,
                position == null ? null : position.latitude().doubleValue(),
                position == null ? null : position.longitude().doubleValue(),
                position == null ? null : position.accuracyMeters(), age,
                destination.getLatitude() == null ? null : destination.getLatitude().doubleValue(),
                destination.getLongitude() == null ? null : destination.getLongitude().doubleValue(),
                destination.getName(), null, null, null, message);
    }

    private static TrackingView withMessage(TrackingView v, String message) {
        return new TrackingView(v.state(), v.volunteerName(), v.latitude(), v.longitude(), v.accuracyMeters(),
                v.secondsSinceUpdate(), v.destinationLatitude(), v.destinationLongitude(), v.destinationName(), null, null,
                null, message);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static String describeAge(long seconds) {
        return seconds < 120 ? seconds + " seconds" : (seconds / 60) + " minutes";
    }

    private static void validate(double latitude, double longitude, Double accuracy) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude) || latitude < -90 || latitude > 90
                || longitude < -180 || longitude > 180) {
            throw new InvalidLocationException("That is not a valid position.");
        }
        if (accuracy != null && (!Double.isFinite(accuracy) || accuracy < 0)) {
            throw new InvalidLocationException("That is not a valid accuracy.");
        }
    }

    private User requireActive(Long userId) {
        return users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
    }

    private static boolean sameOrganization(User user, Organization organization) {
        return user.getRole() == Role.RECIPIENT && user.getOrganization() != null && organization != null
                && user.getOrganization().getId().equals(organization.getId());
    }
}
