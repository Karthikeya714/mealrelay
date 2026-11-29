package com.mealrelay.repository;

import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.ReservationStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DonationReservationRepository extends JpaRepository<DonationReservation, Long> {

    Optional<DonationReservation> findByDonationIdAndStatus(Long donationId, ReservationStatus status);

    List<DonationReservation> findByDonationIdOrderByReservedAtAsc(Long donationId);

    /** Loads the reservation with a row lock (SELECT ... FOR UPDATE), so two releases of it run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from DonationReservation r where r.id = :id")
    Optional<DonationReservation> lockById(@Param("id") Long id);

    long countByRecipientOrganizationIdAndStatus(Long organizationId, ReservationStatus status);

    Page<DonationReservation> findByRecipientOrganizationId(Long organizationId, Pageable pageable);
}
