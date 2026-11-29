package com.mealrelay.repository;

import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.ReservationStatus;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DonationReservationRepository extends JpaRepository<DonationReservation, Long> {

    Optional<DonationReservation> findByDonationIdAndStatus(Long donationId, ReservationStatus status);

    List<DonationReservation> findByDonationIdOrderByReservedAtAsc(Long donationId);
}
