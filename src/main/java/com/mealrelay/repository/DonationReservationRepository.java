package com.mealrelay.repository;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.ReservationStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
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

    List<DonationReservation> findByRecipientOrganizationIdAndStatus(Long organizationId, ReservationStatus status);

    /** Deliveries of an organization that are on the road right now (collected, not yet delivered). */
    @Query("""
            select count(r) from DonationReservation r
             where r.recipientOrganization.id = :organizationId and r.status = :active and r.donation.status = :pickedUp""")
    long countInTransit(@Param("organizationId") Long organizationId, @Param("active") ReservationStatus active,
                        @Param("pickedUp") DonationStatus pickedUp);

    /** The id of a donation's ACTIVE reservation, read without loading it (so it can then be locked and read fresh). */
    @Query("select r.id from DonationReservation r where r.donation.id = :donationId and r.status = :active")
    Optional<Long> findActiveReservationId(@Param("donationId") Long donationId, @Param("active") ReservationStatus active);

    /**
     * ACTIVE reservations whose food is still reserved and whose pickup deadline falls within the reminder window:
     * after {@code now} and at or before {@code until}. Soonest first.
     */
    @Query("""
            select r.id from DonationReservation r join r.donation d
             where r.status = :active and d.status = :reserved and d.pickupDeadline > :now and d.pickupDeadline <= :until
             order by d.pickupDeadline asc, r.id asc""")
    List<Long> findReminderCandidateIds(@Param("now") Instant now, @Param("until") Instant until,
                                        @Param("active") ReservationStatus active,
                                        @Param("reserved") DonationStatus reserved, Pageable pageable);

    Page<DonationReservation> findByRecipientOrganizationId(Long organizationId, Pageable pageable);

    /**
     * Pickup tasks waiting for a volunteer: an ACTIVE reservation whose food is still reserved and not past its
     * deadline, and that has no open (assigned or picked up) pickup. Most urgent first.
     */
    @Query(value = """
            select r from DonationReservation r join r.donation d
             where r.status = :active and d.status = :reserved and d.pickupDeadline > :now
               and not exists (select 1 from PickupAssignment a where a.reservation = r and a.status in :open)
             order by d.pickupDeadline asc, r.id asc""",
            countQuery = """
            select count(r) from DonationReservation r join r.donation d
             where r.status = :active and d.status = :reserved and d.pickupDeadline > :now
               and not exists (select 1 from PickupAssignment a where a.reservation = r and a.status in :open)""")
    Page<DonationReservation> findOpenPickupTasks(@Param("now") Instant now,
                                                  @Param("active") ReservationStatus active,
                                                  @Param("reserved") DonationStatus reserved,
                                                  @Param("open") Collection<AssignmentStatus> open,
                                                  Pageable pageable);
}
