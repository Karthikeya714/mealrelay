package com.mealrelay.repository;

import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.PickupAssignment;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PickupAssignmentRepository extends JpaRepository<PickupAssignment, Long> {

    List<PickupAssignment> findByReservationIdOrderByAssignedAtAsc(Long reservationId);

    boolean existsByReservationIdAndStatusIn(Long reservationId, Collection<AssignmentStatus> statuses);
}
