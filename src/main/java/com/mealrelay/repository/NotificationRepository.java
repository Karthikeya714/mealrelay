package com.mealrelay.repository;

import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByRecipientIdAndReadAtIsNull(Long recipientId);

    Page<Notification> findByRecipientId(Long recipientId, Pageable pageable);

    long countByRecipientIdAndReadAtIsNull(Long recipientId);

    boolean existsByIdAndRecipientId(Long id, Long recipientId);

    List<Notification> findByDonationId(Long donationId);

    /** Marks one of the user's own notifications read. @return 1 if it changed, 0 if it was already read or is not theirs */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.readAt = :now, n.version = n.version + 1, n.updatedAt = :now
             where n.id = :id and n.recipient.id = :userId and n.readAt is null""")
    int markRead(@Param("id") Long id, @Param("userId") Long userId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Notification n set n.readAt = :now, n.version = n.version + 1, n.updatedAt = :now
             where n.recipient.id = :userId and n.readAt is null""")
    int markAllRead(@Param("userId") Long userId, @Param("now") Instant now);

    /** Ids of notifications waiting to be delivered and due, oldest first. */
    @Query("""
            select n.id from Notification n
             where n.status = :pending and (n.nextAttemptAt is null or n.nextAttemptAt <= :now)
             order by n.id""")
    List<Long> findDueIds(@Param("now") Instant now, @Param("pending") NotificationStatus pending, Pageable pageable);

    /**
     * Loads a notification with a row lock, skipping it if another worker already holds the lock, so two servers
     * (or two overlapping runs) never deliver the same notification at the same time.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("select n from Notification n where n.id = :id")
    Optional<Notification> lockForDelivery(@Param("id") Long id);

    /**
     * Creates a once-only notification. If one with the same key exists the statement does nothing, so reminders
     * can be generated again and again without duplicates, even by two servers at the same moment.
     *
     * @return 1 if it was created, 0 if it already existed
     */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into notifications (recipient_user_id, donation_id, type, title, message, link_path, dedupe_key,
                                       status, delivery_attempts, version, created_at, updated_at)
            values (:userId, :donationId, :type, :title, :message, :linkPath, :dedupeKey,
                    'PENDING', 0, 0, :now, :now)
            on conflict (dedupe_key) where dedupe_key is not null do nothing""")
    int insertOnce(@Param("userId") Long userId, @Param("donationId") Long donationId, @Param("type") String type,
                   @Param("title") String title, @Param("message") String message,
                   @Param("linkPath") String linkPath, @Param("dedupeKey") String dedupeKey,
                   @Param("now") Instant now);
}
