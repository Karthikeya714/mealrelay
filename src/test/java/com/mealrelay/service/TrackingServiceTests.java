package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.TrackingView;
import com.mealrelay.dto.TrackingView.EtaSource;
import com.mealrelay.dto.TrackingView.State;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidLocationException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.VolunteerLocationStore;
import com.mealrelay.service.TrackingService.ShareResult;
import com.mealrelay.service.routing.RouteEstimator;
import com.mealrelay.service.routing.RouteEstimator.Route;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Live tracking: who may send and see a position, what is kept, and how honest the arrival time is. */
class TrackingServiceTests extends NotificationTestBase {

    @Autowired
    private TrackingService tracking;
    @Autowired
    private VolunteerLocationStore store;
    @Autowired
    private org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;
    @MockitoBean
    private RouteEstimator router;

    private User volunteer;
    private Reserved reserved;
    private Long assignmentId;

    @BeforeEach
    void onTheWay() {
        volunteer = volunteer();
        reserved = reserved();
        assignmentId = accept(volunteer, reserved);
    }

    private void pickUp() {
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), assignmentId));
    }

    private ShareResult share(User who, double lat, double lon) {
        return TestRoles.as("VOLUNTEER", () -> tracking.share(who.getId(), assignmentId, lat, lon, 12.0));
    }

    private TrackingView track(User who) {
        return TestRoles.as("RECIPIENT", () -> tracking.track(who.getId(), assignmentId));
    }

    private void giveDestination(double lat, double lon) {
        Organization organization = organizations.findById(reserved.recipient().getOrganization().getId()).orElseThrow();
        organization.setCoordinates(BigDecimal.valueOf(lat), BigDecimal.valueOf(lon));
        organizations.saveAndFlush(organization);
    }

    // ---------- who may send ----------

    @Test
    void onlyTheHoldingVolunteerMayShareAndOnlyOnceTheFoodIsOnTheWay() {
        assertThat(share(volunteer, 17.0, 78.0)).isEqualTo(ShareResult.NOT_ALLOWED); // not collected yet
        pickUp();
        assertThat(share(saveUser(Role.VOLUNTEER), 17.0, 78.0)).isEqualTo(ShareResult.NOT_ALLOWED); // someone else's pickup
        assertThat(store.find(assignmentId)).isEmpty();
        assertThat(share(volunteer, 17.0, 78.0)).isEqualTo(ShareResult.STORED);
        assertThat(store.find(assignmentId)).isPresent();
    }

    @Test
    void otherRolesAndDisabledAccountsCannotShare() {
        pickUp();
        for (String role : new String[]{"DONOR", "RECIPIENT", "ADMIN"}) {
            assertThatThrownBy(() -> TestRoles.as(role, () -> tracking.share(volunteer.getId(), assignmentId, 17.0, 78.0, null)))
                    .as(role).isInstanceOf(AccessDeniedException.class);
        }
        User disabled = volunteer;
        disabled.suspend(saveUser(Role.ADMIN), "test", clock.instant());
        users.saveAndFlush(disabled);
        assertThatThrownBy(() -> share(disabled, 17.0, 78.0)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void positionsThatAreNotOnEarthAreRefused() {
        pickUp();
        for (double[] bad : new double[][]{{91, 0}, {-91, 0}, {0, 181}, {0, -181}, {Double.NaN, 0}, {0, Double.POSITIVE_INFINITY}}) {
            assertThatThrownBy(() -> share(volunteer, bad[0], bad[1])).isInstanceOf(InvalidLocationException.class);
        }
        assertThatThrownBy(() -> TestRoles.as("VOLUNTEER", () -> tracking.share(volunteer.getId(), assignmentId, 17.0, 78.0, -5.0)))
                .isInstanceOf(InvalidLocationException.class);
        assertThat(store.find(assignmentId)).isEmpty();
    }

    // ---------- what is kept ----------

    @Test
    void onlyTheLatestPositionIsKeptAndTooFrequentUpdatesAreIgnored() {
        pickUp();
        assertThat(share(volunteer, 17.0, 78.0)).isEqualTo(ShareResult.STORED);
        clock.advance(Duration.ofSeconds(2));
        assertThat(share(volunteer, 18.0, 79.0)).isEqualTo(ShareResult.TOO_SOON);
        assertThat(store.find(assignmentId).orElseThrow().latitude()).isEqualByComparingTo("17.0");

        clock.advance(Duration.ofSeconds(10));
        assertThat(share(volunteer, 18.0, 79.0)).isEqualTo(ShareResult.STORED);
        assertThat(store.find(assignmentId).orElseThrow().latitude()).isEqualByComparingTo("18.0");
        assertThat(jdbcCount()).isEqualTo(1); // replaced, not appended
    }

    private int jdbcCount() {
        return jdbc.queryForObject("select count(*) from volunteer_locations where assignment_id = :id",
                java.util.Map.of("id", assignmentId), Integer.class);
    }

    @Test
    void thePositionIsDeletedWhenSharingStopsOrThePickupEnds() {
        pickUp();
        share(volunteer, 17.0, 78.0);
        TestRoles.run("VOLUNTEER", () -> tracking.stop(volunteer.getId(), assignmentId));
        assertThat(store.find(assignmentId)).isEmpty();

        clock.advance(Duration.ofSeconds(10));
        share(volunteer, 17.0, 78.0);
        assertThat(store.find(assignmentId)).isPresent();
        TestRoles.run("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), assignmentId, "Vehicle broke down"));
        assertThat(store.find(assignmentId)).isEmpty();
        assertThat(share(volunteer, 17.0, 78.0)).isEqualTo(ShareResult.NOT_ALLOWED);
    }

    @Test
    void thePositionIsDeletedWhenTheDeliveryIsConfirmed() {
        pickUp();
        share(volunteer, 17.0, 78.0);
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), assignmentId, "https://app.test")).link());
        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(reserved.recipient().getId(), token, new BigDecimal("5"), null));
        assertThat(store.find(assignmentId)).isEmpty();
    }

    @Test
    void aStrangersStopRequestLooksLikeAMissingPickup() {
        pickUp();
        share(volunteer, 17.0, 78.0);
        assertThatThrownBy(() -> TestRoles.run("VOLUNTEER", () -> tracking.stop(saveUser(Role.VOLUNTEER).getId(), assignmentId)))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(store.find(assignmentId)).isPresent();
    }

    @Test
    void leftoverPositionsAreRemovedAfterTheRetentionTime() {
        pickUp();
        share(volunteer, 17.0, 78.0);
        clock.advance(Duration.ofMinutes(119));
        assertThat(TestRoles.as("ADMIN", () -> tracking.purgeStale())).isZero();
        clock.advance(Duration.ofMinutes(2));
        assertThat(TestRoles.as("ADMIN", () -> tracking.purgeStale())).isEqualTo(1);
        assertThat(store.find(assignmentId)).isEmpty();
    }

    // ---------- who may see ----------

    @Test
    void onlyPeopleOfTheReceivingOrganizationSeeThePosition() {
        pickUp();
        share(volunteer, 17.0, 78.0);
        User colleague = colleagueOf(reserved.recipient());

        assertThat(track(reserved.recipient()).state()).isEqualTo(State.LIVE);
        assertThat(track(colleague).latitude()).isEqualTo(17.0);

        User otherRecipient = saveRecipient(VerificationStatus.VERIFIED);
        assertThatThrownBy(() -> track(otherRecipient)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> TestRoles.as("RECIPIENT", () -> tracking.track(reserved.recipient().getId(), 999_999_999L)))
                .isInstanceOf(ResourceNotFoundException.class);
        for (String role : new String[]{"DONOR", "VOLUNTEER", "ADMIN"}) {
            assertThatThrownBy(() -> TestRoles.as(role, () -> tracking.track(reserved.recipient().getId(), assignmentId)))
                    .as(role).isInstanceOf(AccessDeniedException.class);
        }
    }

    // ---------- states ----------

    @Test
    void theStateFollowsThePickup() {
        assertThat(track(reserved.recipient()).state()).isEqualTo(State.NOT_ON_THE_WAY); // assigned, not collected
        pickUp();
        TrackingView waiting = track(reserved.recipient());
        assertThat(waiting.state()).isEqualTo(State.WAITING_FOR_LOCATION);
        assertThat(waiting.latitude()).isNull();

        share(volunteer, 17.0, 78.0);
        assertThat(track(reserved.recipient()).state()).isEqualTo(State.LIVE);

        clock.advance(Duration.ofSeconds(121));
        TrackingView stale = track(reserved.recipient());
        assertThat(stale.state()).isEqualTo(State.STALE);
        assertThat(stale.etaMinutes()).as("no arrival time from an old position").isNull();
        assertThat(stale.secondsSinceUpdate()).isGreaterThan(120);
    }

    // ---------- arrival time ----------

    @Test
    void aRoadRouteGivesALabelledRoadEstimateAndIsReusedForAWhile() {
        giveDestination(17.4, 78.5);
        when(router.route(any(), any())).thenReturn(Optional.of(new Route(5.04, 601)));
        pickUp();
        share(volunteer, 17.3, 78.4);

        TrackingView first = track(reserved.recipient());
        assertThat(first.etaSource()).isEqualTo(EtaSource.ROAD);
        assertThat(first.etaMinutes()).isEqualTo(11); // 601 s rounds up
        assertThat(first.distanceKm()).isEqualTo(5.0);
        assertThat(first.message()).contains("Road estimate");
        assertThat(first.destinationLatitude()).isEqualTo(17.4);

        track(reserved.recipient());
        verify(router, times(1)).route(any(), any());

        clock.advance(Duration.ofSeconds(31));
        share(volunteer, 17.31, 78.41);
        track(reserved.recipient());
        verify(router, times(2)).route(any(), any());
    }

    @Test
    void whenTheRoutingServiceIsDownTheRoughEstimateIsLabelledAsRough() {
        giveDestination(17.4, 78.5);
        when(router.route(any(), any())).thenReturn(Optional.empty());
        pickUp();
        share(volunteer, 17.3, 78.4);

        TrackingView view = track(reserved.recipient());
        assertThat(view.etaSource()).isEqualTo(EtaSource.ROUGH);
        assertThat(view.message()).contains("Rough estimate");
        // about 15.5 km in a straight line, times 1.4 for the roads, at 25 km/h
        assertThat(view.etaMinutes()).isBetween(50, 56);
        assertThat(view.distanceKm()).isBetween(21.0, 23.0);
    }

    @Test
    void withoutAMapPositionForTheOrganizationThereIsNoArrivalTimeButTheLocationShows() {
        Organization organization = organizations.findById(reserved.recipient().getOrganization().getId()).orElseThrow();
        organization.setCoordinates(null, null);
        organizations.saveAndFlush(organization);
        pickUp();
        share(volunteer, 17.3, 78.4);

        TrackingView view = track(reserved.recipient());
        assertThat(view.state()).isEqualTo(State.LIVE);
        assertThat(view.etaMinutes()).isNull();
        assertThat(view.message()).contains("no map position");
    }
}
