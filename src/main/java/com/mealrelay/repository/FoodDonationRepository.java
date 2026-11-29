package com.mealrelay.repository;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FoodDonationRepository
        extends JpaRepository<FoodDonation, Long>, JpaSpecificationExecutor<FoodDonation> {

    Page<FoodDonation> findByDonorIdAndStatus(Long donorId, DonationStatus status, Pageable pageable);

    Page<FoodDonation> findByStatusAndPickupDeadlineAfter(
            DonationStatus status, Instant deadlineAfter, Pageable pageable);

    /** Rows of {status, count} for one donor; statuses with no donations are absent. */
    @Query("select d.status, count(d) from FoodDonation d where d.donor.id = :donorId group by d.status")
    List<Object[]> countByStatusForDonor(@Param("donorId") Long donorId);
}
