package com.mealrelay.repository;

import com.mealrelay.entity.User;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Emails are stored lowercase, so callers must pass a normalized (lowercase) email. */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    List<User> findByOrganizationIdIn(Collection<Long> organizationIds);
}
