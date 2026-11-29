package com.mealrelay.repository;

import com.mealrelay.entity.Organization;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.VerificationStatus;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrganizationRepository extends JpaRepository<Organization, Long> {

    List<Organization> findByOrganizationTypeAndVerificationStatus(
            OrganizationType organizationType, VerificationStatus verificationStatus);
}
