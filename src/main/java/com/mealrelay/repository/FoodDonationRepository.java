package com.mealrelay.repository;

import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.FoodDonation;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * The atomic claim behind a reservation: one SQL UPDATE that succeeds only if the donation is still
     * AVAILABLE, its deadline has not passed and nobody changed it since it was read ({@code version}).
     * PostgreSQL locks the row for the UPDATE, so a second concurrent claim waits, then re-checks the
     * condition against the committed row and matches nothing.
     *
     * @return 1 if this call claimed the donation, 0 if it did not
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update FoodDonation d
               set d.status = :reserved, d.version = d.version + 1, d.updatedAt = :now
             where d.id = :id and d.status = :available and d.pickupDeadline > :now and d.version = :version""")
    int claim(@Param("id") Long id, @Param("version") long version, @Param("now") Instant now,
              @Param("reserved") DonationStatus reserved, @Param("available") DonationStatus available);

    default int claimIfAvailable(Long id, long version, Instant now) {
        return claim(id, version, now, DonationStatus.RESERVED, DonationStatus.AVAILABLE);
    }

    /** Moves a RESERVED donation to the given status in one conditional UPDATE. @return 1 on success, 0 if it was not RESERVED */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update FoodDonation d
               set d.status = :target, d.version = d.version + 1, d.updatedAt = :now
             where d.id = :id and d.status = :reserved""")
    int releaseReserved(@Param("id") Long id, @Param("target") DonationStatus target, @Param("now") Instant now,
                        @Param("reserved") DonationStatus reserved);

    default int releaseIfReserved(Long id, DonationStatus target, Instant now) {
        return releaseReserved(id, target, now, DonationStatus.RESERVED);
    }

    /** Ids of donations in one of the given statuses whose pickup deadline is at or before {@code now}, most overdue first. */
    @Query("""
            select d.id from FoodDonation d
             where d.status in :statuses and d.pickupDeadline <= :now
             order by d.pickupDeadline asc, d.id asc""")
    List<Long> findOverdueIds(@Param("now") Instant now, @Param("statuses") java.util.Collection<DonationStatus> statuses,
                              Pageable pageable);

    /**
     * Expires an overdue donation in one conditional UPDATE. It matches only a donation that is still in one of the
     * expirable statuses and whose deadline has passed, so food that was picked up or delivered in the meantime is
     * never touched, and running it twice changes nothing the second time.
     *
     * @return 1 if this call expired it, 0 otherwise
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update FoodDonation d
               set d.status = :expired, d.version = d.version + 1, d.updatedAt = :now
             where d.id = :id and d.status in :statuses and d.pickupDeadline <= :now""")
    int expire(@Param("id") Long id, @Param("now") Instant now, @Param("expired") DonationStatus expired,
               @Param("statuses") java.util.Collection<DonationStatus> statuses);

    /**
     * Moves a donation from one status to another in one conditional UPDATE, so a pickup or delivery step
     * changes it only if it is still in the status the step expects. Pending changes are flushed first.
     *
     * @return 1 on success, 0 if the donation was not in the {@code from} status
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update FoodDonation d
               set d.status = :to, d.version = d.version + 1, d.updatedAt = :now
             where d.id = :id and d.status = :from""")
    int transition(@Param("id") Long id, @Param("from") DonationStatus from, @Param("to") DonationStatus to,
                   @Param("now") Instant now);
}
