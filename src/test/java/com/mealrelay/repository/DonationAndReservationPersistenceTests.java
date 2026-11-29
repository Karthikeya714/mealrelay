package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import jakarta.validation.ConstraintViolationException;
import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class DonationAndReservationPersistenceTests extends PersistenceTestBase {

    // ---------- FoodDonation ----------

    @Test
    void savesAndLoadsDonationWithAllModelledFields() {
        User donor = savedUser(Role.DONOR);
        FoodDonation donation = newDonation(donor);
        donation.setDescription("Dal and rice");
        donation.setHandlingNotes("Keep above 60C");
        donation.setAllergenInfo("Contains milk");
        donation.setPickupCoordinates(new BigDecimal("18.520430"), new BigDecimal("73.856744"));
        donations.saveAndFlush(donation);
        em.clear();

        FoodDonation loaded = donations.findById(donation.getId()).orElseThrow();

        assertThat(loaded.getStatus()).isEqualTo(DonationStatus.DRAFT);
        assertThat(loaded.getDonor().getId()).isEqualTo(donor.getId());
        assertThat(loaded.getPickupDeadline()).isEqualTo(donation.getPickupDeadline());
        assertThat(loaded.getPreparedAt()).isEqualTo(donation.getPreparedAt());
        assertThat(loaded.getPickupLatitude()).isEqualByComparingTo("18.520430");
        assertThat(loaded.getHandlingNotes()).isEqualTo("Keep above 60C");
    }

    @Test
    void quantityKeepsExactDecimalValue() {
        User donor = savedUser(Role.DONOR);
        FoodDonation donation = newDonation(donor);
        donation.setQuantity(new BigDecimal("0.125"));
        donations.saveAndFlush(donation);
        em.clear();

        BigDecimal loaded = donations.findById(donation.getId()).orElseThrow().getQuantity();

        assertThat(loaded).isEqualByComparingTo("0.125");
        assertThat(loaded.scale()).isEqualTo(3);
    }

    @Test
    void zeroQuantityFailsBeanValidation() {
        FoodDonation donation = newDonation(savedUser(Role.DONOR));
        donation.setQuantity(BigDecimal.ZERO);

        assertFailsWith(ConstraintViolationException.class, () -> donations.saveAndFlush(donation));
    }

    @Test
    void databaseRejectsNonPositiveQuantityEvenWithoutBeanValidation() {
        FoodDonation donation = savedDonation(savedUser(Role.DONOR));

        assertConstraintViolated("ck_food_donations_quantity_positive", () ->
                jdbc.update("UPDATE food_donations SET quantity = 0 WHERE id = ?", donation.getId()));
    }

    @Test
    void deadlineMustBeAfterPreparationTime() {
        FoodDonation donation = newDonation(savedUser(Role.DONOR));
        donation.setPickupDeadline(donation.getPreparedAt().minus(1, ChronoUnit.MINUTES));

        assertConstraintViolated("ck_food_donations_deadline_after_prepared", () ->
                donations.saveAndFlush(donation));
    }

    @Test
    void databaseRejectsUnknownStatus() {
        FoodDonation donation = savedDonation(savedUser(Role.DONOR));

        assertConstraintViolated("ck_food_donations_status", () ->
                jdbc.update("UPDATE food_donations SET status = 'LOST' WHERE id = ?", donation.getId()));
    }

    @Test
    void rejectedDonationMustHaveAReason() {
        FoodDonation donation = savedDonation(savedUser(Role.DONOR));
        donation.setStatus(DonationStatus.REJECTED);

        assertConstraintViolated("ck_food_donations_rejected_has_reason", () ->
                donations.saveAndFlush(donation));
    }

    @Test
    void rejectedDonationWithReasonIsAccepted() {
        FoodDonation donation = savedDonation(savedUser(Role.DONOR));
        donation.setStatus(DonationStatus.REJECTED);
        donation.setRejectionReason("Packaging was damaged");
        donations.saveAndFlush(donation);
        em.clear();

        assertThat(donations.findById(donation.getId()).orElseThrow().getRejectionReason())
                .isEqualTo("Packaging was damaged");
    }

    @Test
    void blankPickupAddressFailsBeanValidation() {
        FoodDonation donation = newDonation(savedUser(Role.DONOR));
        donation.setPickupAddressLine(" ");

        assertFailsWith(ConstraintViolationException.class, () -> donations.saveAndFlush(donation));
    }

    @Test
    void optimisticLockingVersionIncrementsOnUpdate() {
        FoodDonation donation = savedDonation(savedUser(Role.DONOR));
        long before = donation.getVersion();

        donation.setTitle("Updated title");
        donations.saveAndFlush(donation);

        assertThat(donation.getVersion()).isEqualTo(before + 1);
    }

    @Test
    void findsAvailableDonationsBeforeDeadlineWithPagingAndSorting() {
        User donor = savedUser(Role.DONOR);
        for (int i = 1; i <= 3; i++) {
            FoodDonation d = newDonation(donor);
            d.setStatus(DonationStatus.AVAILABLE);
            d.setPickupDeadline(now().plus(i, ChronoUnit.HOURS));
            donations.save(d);
        }
        FoodDonation expired = newDonation(donor);
        expired.setStatus(DonationStatus.AVAILABLE);
        expired.setPreparedAt(now().minus(5, ChronoUnit.HOURS));
        expired.setPickupDeadline(now().minus(1, ChronoUnit.HOURS));
        donations.save(expired);
        donations.saveAndFlush(newDonation(donor)); // DRAFT: must not appear
        em.clear();

        var page = donations.findByStatusAndPickupDeadlineAfter(DonationStatus.AVAILABLE, now(),
                PageRequest.of(0, 2, Sort.by("pickupDeadline").ascending()));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getContent().get(0).getPickupDeadline())
                .isBefore(page.getContent().get(1).getPickupDeadline());
    }

    @Test
    void findsDonationsByDonorAndStatus() {
        User donor = savedUser(Role.DONOR);
        User other = savedUser(Role.DONOR);
        FoodDonation mine = savedAvailableDonation(donor);
        savedAvailableDonation(other);
        em.clear();

        var page = donations.findByDonorIdAndStatus(donor.getId(), DonationStatus.AVAILABLE, PageRequest.of(0, 10));

        assertThat(page.getContent()).extracting(FoodDonation::getId).containsExactly(mine.getId());
    }

    // ---------- DonationReservation ----------

    private DonationReservation reserveAvailable(FoodDonation donation, User admin) {
        Organization org = savedVerifiedRecipientOrganization(admin);
        return savedReservation(donation, org, savedRecipientUser(org));
    }

    @Test
    void savesAndLoadsActiveReservationWithActor() {
        User admin = savedUser(Role.ADMIN);
        FoodDonation donation = savedAvailableDonation(savedUser(Role.DONOR));
        DonationReservation reservation = reserveAvailable(donation, admin);
        em.clear();

        DonationReservation loaded = reservations
                .findByDonationIdAndStatus(donation.getId(), ReservationStatus.ACTIVE).orElseThrow();

        assertThat(loaded.getId()).isEqualTo(reservation.getId());
        assertThat(loaded.getReservedBy().getRole()).isEqualTo(Role.RECIPIENT);
        assertThat(loaded.getReservedAt()).isNotNull();
        assertThat(loaded.getClosedAt()).isNull();
    }

    @Test
    void secondActiveReservationForSameDonationIsRejectedByDatabase() {
        User admin = savedUser(Role.ADMIN);
        FoodDonation donation = savedAvailableDonation(savedUser(Role.DONOR));
        reserveAvailable(donation, admin);

        assertConstraintViolated("uq_donation_reservations_one_active", () -> reserveAvailable(donation, admin));
    }

    @Test
    void donationCanBeReservedAgainAfterEarlierReservationIsCancelled() {
        User admin = savedUser(Role.ADMIN);
        FoodDonation donation = savedAvailableDonation(savedUser(Role.DONOR));
        DonationReservation first = reserveAvailable(donation, admin);

        first.close(ReservationStatus.CANCELLED, first.getReservedBy(), now(), "Cannot collect in time");
        reservations.saveAndFlush(first);
        DonationReservation second = reserveAvailable(donation, admin);
        em.clear();

        List<DonationReservation> history = reservations.findByDonationIdOrderByReservedAtAsc(donation.getId());
        assertThat(history).extracting(DonationReservation::getStatus)
                .containsExactly(ReservationStatus.CANCELLED, ReservationStatus.ACTIVE);
        assertThat(history.get(0).getCloseReason()).isEqualTo("Cannot collect in time");
        assertThat(history.get(0).getClosedBy().getId()).isEqualTo(first.getReservedBy().getId());
        assertThat(history.get(1).getId()).isEqualTo(second.getId());
    }

    @Test
    void closedReservationMustRecordWhenItClosed() {
        DonationReservation reservation = reserveAvailable(savedAvailableDonation(savedUser(Role.DONOR)),
                savedUser(Role.ADMIN));

        assertConstraintViolated("ck_donation_reservations_closed_consistency", () ->
                jdbc.update("UPDATE donation_reservations SET status = 'CANCELLED' WHERE id = ?",
                        reservation.getId()));
    }

    @Test
    void activeReservationCannotHaveAClosedTimestamp() {
        DonationReservation reservation = reserveAvailable(savedAvailableDonation(savedUser(Role.DONOR)),
                savedUser(Role.ADMIN));

        assertConstraintViolated("ck_donation_reservations_closed_consistency", () ->
                jdbc.update("UPDATE donation_reservations SET closed_at = now() WHERE id = ?",
                        reservation.getId()));
    }

    @Test
    void donationCannotBeDeletedWhileReservationsReferenceIt() {
        FoodDonation donation = savedAvailableDonation(savedUser(Role.DONOR));
        reserveAvailable(donation, savedUser(Role.ADMIN));

        assertConstraintViolated("donation_reservations_donation_id_fkey", () -> jdbc.update("DELETE FROM food_donations WHERE id = ?",
                donation.getId()));
    }
}
