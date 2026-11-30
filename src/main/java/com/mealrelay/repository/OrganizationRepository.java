package com.mealrelay.repository;

import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.VerificationStatus;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrganizationRepository extends JpaRepository<Organization, Long> {

    List<Organization> findByOrganizationTypeAndVerificationStatus(
            OrganizationType organizationType, VerificationStatus verificationStatus);

    Page<Organization> findByOrganizationTypeAndVerificationStatus(
            OrganizationType organizationType, VerificationStatus verificationStatus, Pageable pageable);

    Page<Organization> findByOrganizationType(OrganizationType organizationType, Pageable pageable);

    /** Locks the organization row (SELECT ... FOR UPDATE) so one organization's reservations run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Organization o where o.id = :id")
    Optional<Organization> lockById(@Param("id") Long id);
}
