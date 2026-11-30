package com.mealrelay.repository;

import com.mealrelay.entity.Complaint;
import com.mealrelay.entity.ComplaintCategory;
import com.mealrelay.entity.ComplaintStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ComplaintRepository extends JpaRepository<Complaint, Long> {

    Page<Complaint> findByReporterId(Long reporterId, Pageable pageable);

    Page<Complaint> findByStatusIn(Collection<ComplaintStatus> statuses, Pageable pageable);

    long countByReporterIdAndStatusIn(Long reporterId, Collection<ComplaintStatus> statuses);

    boolean existsByReporterIdAndDonationIdAndCategoryAndStatusIn(Long reporterId, Long donationId,
                                                                  ComplaintCategory category,
                                                                  Collection<ComplaintStatus> statuses);

    /** Loads the complaint with a row lock, so two administrators deciding at once run one after the other. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Complaint c where c.id = :id")
    Optional<Complaint> lockById(@Param("id") Long id);
}
