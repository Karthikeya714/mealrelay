package com.mealrelay.repository;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.PickupAssignment;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PickupAssignmentRepository extends JpaRepository<PickupAssignment, Long> {

    List<PickupAssignment> findByReservationIdOrderByAssignedAtAsc(Long reservationId);

    List<PickupAssignment> findByReservationDonationIdOrderByAssignedAtAsc(Long donationId);

    boolean existsByReservationIdAndStatusIn(Long reservationId, Collection<AssignmentStatus> statuses);

    long countByVolunteerIdAndStatusIn(Long volunteerId, Collection<AssignmentStatus> statuses);

    List<PickupAssignment> findByVolunteerIdAndStatus(Long volunteerId, AssignmentStatus status);

    List<PickupAssignment> findByVolunteerId(Long volunteerId, Pageable pageable);

    Optional<PickupAssignment> findFirstByReservationIdAndStatusIn(Long reservationId,
                                                                   Collection<AssignmentStatus> statuses);

    /** The reservation an assignment belongs to, read without loading the assignment (see PickupService locking). */
    @Query("select a.reservation.id from PickupAssignment a where a.id = :id")
    Optional<Long> findReservationIdById(@Param("id") Long id);

    /** Loads the assignment with a row lock (SELECT ... FOR UPDATE), so changes to one assignment run in turn. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PickupAssignment a where a.id = :id")
    Optional<PickupAssignment> lockById(@Param("id") Long id);

    /** The open assignment of a reservation, locked. Used when a reservation is released. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PickupAssignment a where a.reservation.id = :reservationId and a.status in :statuses")
    List<PickupAssignment> lockOpenByReservationId(@Param("reservationId") Long reservationId,
                                                   @Param("statuses") Collection<AssignmentStatus> statuses);
}
