package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.mealrelay.TestRoles;
import com.mealrelay.dto.Analytics.Activity;
import com.mealrelay.dto.Analytics.AdminDashboard;
import com.mealrelay.dto.Analytics.DeliveryRow;
import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.dto.Analytics.UnitQuantity;
import com.mealrelay.dto.PickupView;
import com.mealrelay.entity.Complaint;
import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidFilterException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

/** Metric accuracy: figures come from delivery confirmations, units stay apart, nothing is counted twice. */
class AnalyticsServiceTests extends NotificationTestBase {

    @Autowired
    private AnalyticsService analytics;
    @Autowired
    private JdbcTemplate jdbc;

    private User admin;

    @BeforeEach
    void admin() {
        admin = saveUser(Role.ADMIN);
    }

    // ---------- data helpers ----------

    private FoodDonation donation(User donorUser, DonationStatus status, QuantityUnit unit, String quantity, String city) {
        FoodDonation d = saveDonation(donorUser, status);
        d.setUnit(unit);
        d.setQuantity(new BigDecimal(quantity));
        d.setPickupCity(city);
        return donationRepository.saveAndFlush(d);
    }

    /** A donation that was reserved by the recipient, collected by the recipient itself and delivered with a confirmed quantity. */
    private Long delivered(User donorUser, User recipient, QuantityUnit unit, String listed, String received, String city) {
        FoodDonation d = donation(donorUser, DonationStatus.AVAILABLE, unit, listed, city);
        Long donationId = d.getId();
        var made = TestRoles.as("RECIPIENT", () -> reservationService.reserve(recipient.getId(), donationId));
        PickupView p = TestRoles.as("RECIPIENT", () -> pickupService.arrangeSelfCollection(recipient.getId(), made.id()));
        TestRoles.run("RECIPIENT", () -> pickupService.markPickedUp(recipient.getId(), p.id()));
        TestRoles.run("RECIPIENT", () -> pickupService.confirmSelfDelivery(recipient.getId(), p.id(), new BigDecimal(received), null));
        return donationId;
    }

    private void settle() {
        entityManager.flush();
    }

    private AdminDashboard dashboard(Filter f) {
        settle();
        return TestRoles.as("ADMIN", () -> analytics.adminDashboard(admin.getId(), f));
    }

    private static BigDecimal of(List<UnitQuantity> list, QuantityUnit unit) {
        return list.stream().filter(q -> q.unit() == unit).map(UnitQuantity::quantity).findFirst().orElse(null);
    }

    // ---------- accuracy ----------

    @Test
    void anEmptyPlatformReportsZeros() {
        AdminDashboard d = dashboard(Filter.none());

        assertThat(d.donations()).isZero();
        assertThat(d.delivered().completedDeliveries()).isZero();
        assertThat(d.delivered().received()).isEmpty();
        assertThat(d.failedPickupAttempts()).isZero();
        assertThat(d.deliveredPerDay()).isEmpty();
    }

    @Test
    void deliveredQuantitiesComeFromTheConfirmationsNotTheListings() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "4.5", "Pune");
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "3", "Pune");

        AdminDashboard d = dashboard(Filter.none());

        assertThat(d.delivered().completedDeliveries()).isEqualTo(3);
        assertThat(of(d.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("12.5");
        assertThat(of(d.delivered().listedForThese(), QuantityUnit.KILOGRAM)).as("what donors listed for the same food")
                .isEqualByComparingTo("15");
    }

    @Test
    void unitsAreNeverAddedTogether() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(donor, recipient, QuantityUnit.LITRE, "10", "9", "Pune");
        delivered(donor, recipient, QuantityUnit.PORTION, "40", "40", "Pune");
        delivered(donor, recipient, QuantityUnit.ITEM, "12", "12", "Pune");

        AdminDashboard d = dashboard(Filter.none());

        assertThat(d.delivered().completedDeliveries()).isEqualTo(4);
        assertThat(d.delivered().received()).hasSize(4);
        assertThat(of(d.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("5");
        assertThat(of(d.delivered().received(), QuantityUnit.LITRE)).isEqualByComparingTo("9");
        assertThat(of(d.delivered().received(), QuantityUnit.PORTION)).isEqualByComparingTo("40");
        assertThat(of(d.delivered().received(), QuantityUnit.ITEM)).isEqualByComparingTo("12");
    }

    @Test
    void listedReservedAndCollectedAreSeparateAndOnlyDeliveredIsConfirmed() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        donation(donor, DonationStatus.DRAFT, QuantityUnit.KILOGRAM, "100", "Pune");
        donation(donor, DonationStatus.CANCELLED, QuantityUnit.KILOGRAM, "200", "Pune");
        donation(donor, DonationStatus.AVAILABLE, QuantityUnit.KILOGRAM, "1", "Pune");
        donation(donor, DonationStatus.RESERVED, QuantityUnit.KILOGRAM, "2", "Pune");
        donation(donor, DonationStatus.PICKED_UP, QuantityUnit.KILOGRAM, "4", "Pune");
        donation(donor, DonationStatus.EXPIRED, QuantityUnit.KILOGRAM, "8", "Pune");
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "16", "15", "Pune");

        AdminDashboard d = dashboard(Filter.none());

        assertThat(of(d.listed(), QuantityUnit.KILOGRAM)).as("published, not withdrawn: 1+2+4+8+16").isEqualByComparingTo("31");
        assertThat(of(d.reserved(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("2");
        assertThat(of(d.collected(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("4");
        assertThat(of(d.delivered().received(), QuantityUnit.KILOGRAM)).as("confirmed, and less than the 16 listed").isEqualByComparingTo("15");
        assertThat(d.donations()).as("every donation once, in exactly one status").isEqualTo(7);
        Map<DonationStatus, Long> byStatus = d.byStatus().stream().collect(Collectors.toMap(s -> s.status(), s -> s.donations()));
        assertThat(byStatus).containsEntry(DonationStatus.DRAFT, 1L).containsEntry(DonationStatus.COMPLETED, 1L)
                .containsEntry(DonationStatus.RESERVED, 1L);
    }

    // ---------- duplicate counting and unconfirmed deliveries ----------

    @Test
    void aDonationWithTwoConfirmationsIsStillCountedOnce() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long donationId = delivered(donor, recipient, QuantityUnit.KILOGRAM, "10", "10", "Pune");
        settle();
        // data that should not exist, but must never inflate the figures: a second delivered assignment with its own confirmation
        Long reservationId = jdbc.queryForObject("select id from donation_reservations where donation_id = ?", Long.class, donationId);
        jdbc.update("insert into pickup_assignments (reservation_id, transport_mode, status, picked_up_at, delivered_at) "
                + "values (?, 'RECIPIENT_TRANSPORT', 'DELIVERED', now(), now())", reservationId);
        Long secondAssignment = jdbc.queryForObject("select max(id) from pickup_assignments where reservation_id = ?", Long.class, reservationId);
        Long confirmer = jdbc.queryForObject("select confirmed_by_user_id from delivery_confirmations limit 1", Long.class);
        jdbc.update("insert into delivery_confirmations (assignment_id, status, delivered_quantity, confirmed_by_user_id, confirmed_at) "
                + "values (?, 'CONFIRMED', 7, ?, now() + interval '1 minute')", secondAssignment, confirmer);

        AdminDashboard d = dashboard(Filter.none());

        assertThat(jdbc.queryForObject("select count(*) from delivery_confirmations where status = 'CONFIRMED'", Long.class)).isEqualTo(2);
        assertThat(d.delivered().completedDeliveries()).as("one donation, one delivery").isEqualTo(1);
        assertThat(of(d.delivered().received(), QuantityUnit.KILOGRAM)).as("the latest confirmation, not the sum of both")
                .isEqualByComparingTo("7");
        assertThat(of(d.delivered().listedForThese(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("10");
    }

    @Test
    void deliveriesThatWereNeverConfirmedAreNotCounted() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long donationId = delivered(donor, recipient, QuantityUnit.KILOGRAM, "10", "10", "Pune");
        settle();

        for (String notConfirmed : new String[]{"PENDING", "REJECTED", "DISPUTED"}) {
            jdbc.update("update delivery_confirmations set status = ?, confirmed_at = null, confirmed_by_user_id = null, "
                    + "delivered_quantity = null where assignment_id in (select a.id from pickup_assignments a "
                    + "join donation_reservations r on r.id = a.reservation_id where r.donation_id = ?)", notConfirmed, donationId);

            AdminDashboard d = dashboard(Filter.none());

            assertThat(d.delivered().completedDeliveries()).as(notConfirmed).isZero();
            assertThat(d.delivered().received()).as(notConfirmed).isEmpty();
        }
    }

    @Test
    void failedPickupsCountAttemptsAndTheDistinctDonationsTheyAffected() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User volunteer = saveUser(Role.VOLUNTEER);
        Reserved r = reservedBy(recipient);
        for (int attempt = 0; attempt < 2; attempt++) {
            Long id = accept(volunteer, r);
            TestRoles.run("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), id, "nobody home"));
        }
        Reserved other = reservedBy(recipient);
        Long failedOnce = accept(volunteer, other);
        TestRoles.run("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), failedOnce, "closed"));

        AdminDashboard d = dashboard(Filter.none());

        assertThat(d.failedPickupAttempts()).isEqualTo(3);
        assertThat(d.donationsWithFailedPickups()).isEqualTo(2);
    }

    @Test
    void cancelledPickupsAreNotFailures() {
        Reserved r = reserved();
        User volunteer = saveUser(Role.VOLUNTEER);
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.cancel(volunteer.getId(), id, null));

        assertThat(dashboard(Filter.none()).failedPickupAttempts()).isZero();
    }

    // ---------- dashboard counts ----------

    @Test
    void theDashboardCountsPendingSuspendedAndComplaints() {
        long pendingBefore = dashboard(Filter.none()).pendingOrganizations();
        long suspendedBefore = dashboard(Filter.none()).suspendedAccounts();
        long complaintsBefore = dashboard(Filter.none()).openComplaints();
        saveRecipient(VerificationStatus.PENDING);
        saveRecipient(VerificationStatus.PENDING);
        saveRecipient(VerificationStatus.VERIFIED);
        User suspended = saveUser(Role.DONOR);
        suspended.suspend(admin, "test", Instant.now());
        users.saveAndFlush(suspended);
        Reserved r = reserved();
        complaintRepository().saveAndFlush(new Complaint(r.recipient(), donationRepository.findById(r.donationId()).orElseThrow(),
                ComplaintCategory.OTHER, "Something is wrong"));

        AdminDashboard d = dashboard(Filter.none());

        assertThat(d.pendingOrganizations() - pendingBefore).isEqualTo(2);
        assertThat(d.suspendedAccounts() - suspendedBefore).isEqualTo(1);
        assertThat(d.openComplaints() - complaintsBefore).isEqualTo(1);
    }

    private com.mealrelay.repository.ComplaintRepository complaintRepository() {
        return complaints;
    }

    @Autowired
    private com.mealrelay.repository.ComplaintRepository complaints;

    // ---------- filters ----------

    @Test
    void theDateRangeFiltersDeliveriesByConfirmationDayAndIncludesTheWholeLastDay() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long early = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        Long middle = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "4", "Pune");
        Long late = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "3", "Pune");
        settle();
        var zone = appProperties.timeZone();
        LocalDate day = LocalDate.now(zone);
        move(early, day.minusDays(10).atTime(9, 0).atZone(zone).toInstant());
        move(middle, day.minusDays(5).atTime(23, 59, 59).atZone(zone).toInstant());   // the last second of the end day
        move(late, day.minusDays(1).atTime(0, 0).atZone(zone).toInstant());

        Filter upToMiddle = Filter.none().withDates(day.minusDays(7), day.minusDays(5));
        Filter fromLate = Filter.none().withDates(day.minusDays(1), null);

        assertThat(of(dashboard(upToMiddle).delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("4");
        assertThat(of(dashboard(fromLate).delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("3");
        assertThat(of(dashboard(Filter.none().withDates(null, day.minusDays(10))).delivered().received(), QuantityUnit.KILOGRAM))
                .isEqualByComparingTo("5");
        assertThat(dashboard(Filter.none().withDates(day.minusDays(4), day.minusDays(2))).delivered().completedDeliveries()).isZero();
    }

    private void move(Long donationId, Instant confirmedAt) {
        jdbc.update("update delivery_confirmations set confirmed_at = ? where assignment_id in (select a.id from pickup_assignments a "
                + "join donation_reservations r on r.id = a.reservation_id where r.donation_id = ?)",
                java.sql.Timestamp.from(confirmedAt), donationId);
    }

    @Test
    void deliveriesPerDayFollowTheConfiguredTimeZone() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long a = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        Long b = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "2", "Pune");
        Long c = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "1", "Pune");
        settle();
        var zone = appProperties.timeZone();
        LocalDate day = LocalDate.now(zone).minusDays(3);
        move(a, ZonedDateTime.of(day, java.time.LocalTime.of(23, 30), zone).toInstant());
        move(b, ZonedDateTime.of(day.plusDays(1), java.time.LocalTime.of(0, 30), zone).toInstant());
        move(c, ZonedDateTime.of(day.plusDays(1), java.time.LocalTime.of(12, 0), zone).toInstant());

        var points = dashboard(Filter.none()).deliveredPerDay();

        assertThat(points).hasSize(2);
        assertThat(points.get(0).day()).isEqualTo(day);
        assertThat(points.get(0).deliveries()).isEqualTo(1);
        assertThat(points.get(0).received()).isEqualByComparingTo("5");
        assertThat(points.get(1).day()).isEqualTo(day.plusDays(1));
        assertThat(points.get(1).deliveries()).isEqualTo(2);
        assertThat(points.get(1).received()).isEqualByComparingTo("3");
    }

    @Test
    void theChartSeriesIsForOneUnitOnly() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(donor, recipient, QuantityUnit.LITRE, "10", "10", "Pune");

        var kilograms = dashboard(Filter.none().withChartUnit(QuantityUnit.KILOGRAM)).deliveredPerDay();
        var litres = dashboard(Filter.none().withChartUnit(QuantityUnit.LITRE)).deliveredPerDay();
        var portions = dashboard(Filter.none().withChartUnit(QuantityUnit.PORTION)).deliveredPerDay();

        assertThat(kilograms.get(0).received()).isEqualByComparingTo("5");
        assertThat(litres.get(0).received()).isEqualByComparingTo("10");
        assertThat(portions).isEmpty();
    }

    @Test
    void participantCityAndStatusFiltersNarrowTheFigures() {
        User donorA = saveUser(Role.DONOR);
        User donorB = saveUser(Role.DONOR);
        User recipientX = saveRecipient(VerificationStatus.VERIFIED);
        User recipientY = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donorA, recipientX, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(donorB, recipientX, QuantityUnit.KILOGRAM, "5", "4", "Mumbai");
        delivered(donorA, recipientY, QuantityUnit.KILOGRAM, "5", "3", "Pune");
        donation(donorA, DonationStatus.AVAILABLE, QuantityUnit.KILOGRAM, "9", "Pune");

        Filter byDonorA = Filter.none().forDonor(donorA.getId());
        Filter byRecipientX = Filter.none().forRecipientOrganization(recipientX.getOrganization().getId());
        Filter inMumbai = Filter.none().withCity("mumbai");
        Filter completedOnly = Filter.none().withStatus(DonationStatus.COMPLETED).forDonor(donorA.getId());
        Filter availableOnly = Filter.none().withStatus(DonationStatus.AVAILABLE).forDonor(donorA.getId());

        assertThat(of(dashboard(byDonorA).delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("8");
        assertThat(of(dashboard(byRecipientX).delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("9");
        assertThat(of(dashboard(inMumbai).delivered().received(), QuantityUnit.KILOGRAM)).as("city match ignores case").isEqualByComparingTo("4");
        assertThat(dashboard(completedOnly).donations()).isEqualTo(2);
        assertThat(dashboard(availableOnly).donations()).isEqualTo(1);
        assertThat(dashboard(availableOnly).delivered().completedDeliveries()).as("a status filter applies to deliveries too").isZero();
    }

    @Test
    void textSearchesMatchPartsOfNamesAndEmailsAndTreatPercentSignsLiterally() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        String donorFragment = donor.getEmail().substring(2, 7);
        String orgFragment = recipient.getOrganization().getName().substring(0, 4);

        assertThat(dashboard(Filter.none().withText(donorFragment, null, null)).delivered().completedDeliveries()).isEqualTo(1);
        assertThat(dashboard(Filter.none().withText(null, orgFragment, null)).delivered().completedDeliveries()).isEqualTo(1);
        assertThat(dashboard(Filter.none().withText("no-such-person", null, null)).delivered().completedDeliveries()).isZero();
        assertThat(dashboard(Filter.none().withText("%", null, null)).delivered().completedDeliveries()).as("% is not a wildcard").isZero();
        assertThat(dashboard(Filter.none().withText("_", null, null)).delivered().completedDeliveries()).as("_ is not a wildcard").isZero();
        assertThat(dashboard(Filter.none().withText("'; drop table users; --", null, null)).donations()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from users", Long.class)).isPositive();
    }

    @Test
    void aVolunteerFilterFindsTheDeliveriesThatVolunteerCarried() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User volunteer = saveUser(Role.VOLUNTEER);
        User otherVolunteer = saveUser(Role.VOLUNTEER);
        Reserved r = reservedBy(recipient);
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), id, "https://app.test")).link());
        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(recipient.getId(), token, new BigDecimal("4"), null));
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");

        assertThat(dashboard(Filter.none().forVolunteer(volunteer.getId())).delivered().completedDeliveries()).isEqualTo(1);
        assertThat(dashboard(Filter.none().forVolunteer(otherVolunteer.getId())).delivered().completedDeliveries()).isZero();
        assertThat(dashboard(Filter.none().withText(null, null, volunteer.getDisplayName())).delivered().completedDeliveries())
                .as("the display name is the same for every test volunteer").isGreaterThanOrEqualTo(1);
    }

    @Test
    void anImpossibleFilterIsRefusedWithAClearMessage() {
        settle();
        LocalDate today = LocalDate.now();

        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.adminDashboard(admin.getId(),
                Filter.none().withDates(today, today.minusDays(1)))))
                .isInstanceOf(InvalidFilterException.class).hasMessageContaining("start date");
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.adminDashboard(admin.getId(),
                Filter.none().withCity("x".repeat(101)))))
                .isInstanceOf(InvalidFilterException.class);
    }

    // ---------- the delivery report ----------

    @Test
    void theDeliveryReportIsPagedNewestFirstWithNamesAndBothQuantities() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        Long first = delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        Long second = delivered(donor, recipient, QuantityUnit.LITRE, "8", "6.5", "Mumbai");
        Long third = delivered(donor, recipient, QuantityUnit.KILOGRAM, "9", "9", "Pune");
        settle();
        move(first, Instant.now().minusSeconds(3000));
        move(second, Instant.now().minusSeconds(2000));
        move(third, Instant.now().minusSeconds(1000));

        Page<DeliveryRow> page1 = TestRoles.as("ADMIN", () -> analytics.deliveryReport(admin.getId(), Filter.none(), 0, 2));
        Page<DeliveryRow> page2 = TestRoles.as("ADMIN", () -> analytics.deliveryReport(admin.getId(), Filter.none(), 1, 2));

        assertThat(page1.getTotalElements()).isEqualTo(3);
        assertThat(page1.getContent()).extracting(DeliveryRow::donationId).containsExactly(third, second);
        assertThat(page2.getContent()).extracting(DeliveryRow::donationId).containsExactly(first);
        DeliveryRow row = page1.getContent().get(1);
        assertThat(row.unit()).isEqualTo(QuantityUnit.LITRE);
        assertThat(row.listed()).isEqualByComparingTo("8");
        assertThat(row.received()).isEqualByComparingTo("6.5");
        assertThat(row.recipientName()).isEqualTo(recipient.getOrganization().getName());
        assertThat(row.city()).isEqualTo("Mumbai");
        assertThat(row.donorName()).isNotBlank();
    }

    @Test
    void thePageSizeIsCappedAndNegativePagesAreTreatedAsTheFirst() {
        settle();

        Page<DeliveryRow> page = TestRoles.as("ADMIN", () -> analytics.deliveryReport(admin.getId(), Filter.none(), -5, 100_000));

        assertThat(page.getSize()).isEqualTo(100);
        assertThat(page.getNumber()).isZero();
    }

    // ---------- authorization ----------

    @Test
    void onlyActiveAdministratorsSeeTheAdministrationReports() {
        User donor = saveUser(Role.DONOR);
        User disabledAdmin = saveUser(Role.ADMIN);
        disabledAdmin.setEnabled(false);
        users.saveAndFlush(disabledAdmin);
        settle();

        for (String role : new String[]{"DONOR", "RECIPIENT", "VOLUNTEER"}) {
            assertThatThrownBy(() -> TestRoles.run(role, () -> analytics.adminDashboard(admin.getId(), Filter.none())))
                    .as(role).isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> TestRoles.run(role, () -> analytics.deliveryReport(admin.getId(), Filter.none(), 0, 10)))
                    .as(role).isInstanceOf(AccessDeniedException.class);
        }
        // the right role in the session but the wrong person (not an admin, or a disabled admin)
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.adminDashboard(donor.getId(), Filter.none())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.adminDashboard(disabledAdmin.getId(), Filter.none())))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ---------- a person's own history ----------

    @Test
    void aDonorSeesOnlyTheirOwnHistory() {
        User mine = saveUser(Role.DONOR);
        User theirs = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(mine, recipient, QuantityUnit.KILOGRAM, "5", "4", "Pune");
        delivered(theirs, recipient, QuantityUnit.KILOGRAM, "50", "50", "Pune");
        donation(mine, DonationStatus.AVAILABLE, QuantityUnit.KILOGRAM, "2", "Pune");
        donation(theirs, DonationStatus.AVAILABLE, QuantityUnit.KILOGRAM, "200", "Pune");
        settle();

        Activity a = TestRoles.as("DONOR", () -> analytics.myActivity(mine.getId(), Filter.none()));

        assertThat(a.donations()).isEqualTo(2);
        assertThat(a.delivered().completedDeliveries()).isEqualTo(1);
        assertThat(of(a.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("4");
        assertThat(of(a.listed(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("7");
    }

    @Test
    void aRecipientOrganizationSeesWhatItReceivedAndColleaguesShareIt() {
        User donor = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User colleague = colleagueOf(recipient);
        User other = saveRecipient(VerificationStatus.VERIFIED);
        delivered(donor, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(donor, other, QuantityUnit.KILOGRAM, "50", "50", "Pune");
        settle();

        Activity mine = TestRoles.as("RECIPIENT", () -> analytics.myActivity(recipient.getId(), Filter.none()));
        Activity colleagues = TestRoles.as("RECIPIENT", () -> analytics.myActivity(colleague.getId(), Filter.none()));

        assertThat(of(mine.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("5");
        assertThat(of(colleagues.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("5");
    }

    @Test
    void aVolunteerSeesTheirPickupsAndWhatTheyCarried() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        User volunteer = saveUser(Role.VOLUNTEER);
        Reserved r = reservedBy(recipient);
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        String token = QrTestSupport.tokenOf(TestRoles.as("VOLUNTEER",
                () -> pickupService.createHandoverCode(volunteer.getId(), id, "https://app.test")).link());
        TestRoles.run("RECIPIENT", () -> pickupService.confirmHandover(recipient.getId(), token, new BigDecimal("3"), null));
        Reserved failed = reservedBy(recipient);
        Long failedId = accept(volunteer, failed);
        TestRoles.run("VOLUNTEER", () -> pickupService.fail(volunteer.getId(), failedId, "closed"));
        settle();

        Activity a = TestRoles.as("VOLUNTEER", () -> analytics.myActivity(volunteer.getId(), Filter.none()));

        assertThat(a.delivered().completedDeliveries()).isEqualTo(1);
        assertThat(of(a.delivered().received(), QuantityUnit.KILOGRAM)).isEqualByComparingTo("3");
        assertThat(a.failedPickupAttempts()).isEqualTo(1);
        assertThat(a.pickups()).extracting(p -> p.status() + ":" + p.count()).contains("DELIVERED:1", "FAILED:1");
    }

    @Test
    void aRequestCannotAskForSomeoneElsesHistory() {
        User mine = saveUser(Role.DONOR);
        User theirs = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(theirs, recipient, QuantityUnit.KILOGRAM, "50", "50", "Pune");
        settle();
        Filter nosy = Filter.none().forDonor(theirs.getId()).forRecipientOrganization(recipient.getOrganization().getId());

        Activity a = TestRoles.as("DONOR", () -> analytics.myActivity(mine.getId(), nosy));
        Page<DeliveryRow> rows = TestRoles.as("DONOR", () -> analytics.myDeliveries(mine.getId(), nosy, 0, 10));

        assertThat(a.delivered().completedDeliveries()).isZero();
        assertThat(rows.getTotalElements()).isZero();
    }

    @Test
    void myDeliveriesListsOnlyMyOwnWithPaging() {
        User mine = saveUser(Role.DONOR);
        User theirs = saveUser(Role.DONOR);
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        delivered(mine, recipient, QuantityUnit.KILOGRAM, "5", "5", "Pune");
        delivered(mine, recipient, QuantityUnit.KILOGRAM, "5", "4", "Pune");
        delivered(theirs, recipient, QuantityUnit.KILOGRAM, "5", "3", "Pune");
        settle();

        Page<DeliveryRow> page = TestRoles.as("DONOR", () -> analytics.myDeliveries(mine.getId(), Filter.none(), 0, 1));

        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getTotalPages()).isEqualTo(2);
    }

    @Test
    void historyIsRefusedToAdminsDisabledUsersAndTheWrongRole() {
        User donor = saveUser(Role.DONOR);
        User disabled = saveUser(Role.DONOR);
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        settle();

        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.myActivity(admin.getId(), Filter.none())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("DONOR", () -> analytics.myActivity(disabled.getId(), Filter.none())))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> TestRoles.run("ADMIN", () -> analytics.myActivity(donor.getId(), Filter.none())))
                .isInstanceOf(AccessDeniedException.class);
    }
}
