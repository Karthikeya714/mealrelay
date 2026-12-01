package com.mealrelay.repository;

import com.mealrelay.entity.User;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Long> {

    /** Emails are stored lowercase, so callers must pass a normalized (lowercase) email. */
    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByRole(com.mealrelay.entity.Role role);

    List<User> findByOrganizationIdIn(Collection<Long> organizationIds);

    List<User> findByRoleAndEnabledTrue(com.mealrelay.entity.Role role);

    /** What a signed-in session is checked against on every request. */
    record AccountState(boolean enabled, long securityStamp) {
    }

    /** Whether the account may still be used, and its security stamp; empty if the account no longer exists. */
    @Query("select new com.mealrelay.repository.UserRepository$AccountState(u.enabled, u.securityStamp) from User u where u.id = :id")
    Optional<AccountState> findAccountStateById(@Param("id") Long id);

    /**
     * Accounts for the administrator's list. {@code search} is a lowercase fragment of the email or name, or an empty
     * string for all; {@code suspendedFilter} is 0 for all, 1 for active only and 2 for disabled only.
     */
    @Query("""
            select u from User u
             where (:role is null or u.role = :role)
               and (:suspendedFilter = 0 or (:suspendedFilter = 1 and u.enabled = true) or (:suspendedFilter = 2 and u.enabled = false))
               and (:search = '' or lower(u.email) like concat('%', :search, '%') or lower(u.displayName) like concat('%', :search, '%'))""")
    org.springframework.data.domain.Page<User> searchAccounts(@Param("role") com.mealrelay.entity.Role role,
                                                              @Param("suspendedFilter") int suspendedFilter,
                                                              @Param("search") String search,
                                                              org.springframework.data.domain.Pageable pageable);

    /** Loads the user with a row lock, so one person's concurrent requests (such as accepting pickups) run in turn. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.id = :id")
    Optional<User> lockById(@Param("id") Long id);
}
