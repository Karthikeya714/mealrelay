package com.mealrelay.repository;

import com.mealrelay.entity.DeliveryConfirmation;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryConfirmationRepository extends JpaRepository<DeliveryConfirmation, Long> {

    Optional<DeliveryConfirmation> findByAssignmentId(Long assignmentId);
}
