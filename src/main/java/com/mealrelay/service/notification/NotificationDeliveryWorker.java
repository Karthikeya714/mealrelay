package com.mealrelay.service.notification;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.repository.NotificationRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Delivers one notification in its own transaction, so a failure here never affects another notification.
 *
 * <p>The row is locked with {@code SELECT ... FOR UPDATE SKIP LOCKED}: if another worker (another server, or an
 * overlapping run) already holds it, this one skips it instead of delivering it twice. A notification that is not
 * pending or not yet due is left alone, so running the dispatcher again is always safe.
 */
@Component
public class NotificationDeliveryWorker {

    private static final Logger log = LoggerFactory.getLogger(NotificationDeliveryWorker.class);

    /** What happened to one notification in this call. */
    public enum Outcome {
        DELIVERED, RETRY_SCHEDULED, FAILED, SKIPPED
    }

    private final NotificationRepository notifications;
    private final List<NotificationChannel> channels;
    private final SchedulingProperties properties;

    public NotificationDeliveryWorker(NotificationRepository notifications, List<NotificationChannel> channels,
                                      SchedulingProperties properties) {
        this.notifications = notifications;
        this.channels = channels;
        this.properties = properties;
    }

    @Transactional
    public Outcome deliver(Long notificationId, Instant now) {
        Notification n = notifications.lockForDelivery(notificationId).orElse(null);
        if (n == null || n.getStatus() != NotificationStatus.PENDING
                || (n.getNextAttemptAt() != null && n.getNextAttemptAt().isAfter(now))) {
            return Outcome.SKIPPED;
        }
        NotificationChannel.Delivery delivery = new NotificationChannel.Delivery(n.getId(), n.getRecipient().getId(),
                n.getType().name(), n.getTitle(), n.getMessage(), n.getLinkPath());

        for (NotificationChannel channel : channels) {
            try {
                channel.deliver(delivery);
            } catch (DeliveryException e) {
                if (!e.isTransient()) {
                    return failed(n, now, channel, "permanent failure");
                }
                return retryOrGiveUp(n, now, channel, "transient failure");
            } catch (RuntimeException e) {
                // an unexpected error is treated as passing: the channel may work next time
                return retryOrGiveUp(n, now, channel, e.getClass().getSimpleName());
            }
        }
        n.markDelivered(now);
        return Outcome.DELIVERED;
    }

    private Outcome failed(Notification n, Instant now, NotificationChannel channel, String why) {
        n.markFailed(now);
        log.warn("Notification id={} failed on channel {} ({}) after {} attempt(s)", n.getId(), channel.name(), why,
                n.getDeliveryAttempts());
        return Outcome.FAILED;
    }

    private Outcome retryOrGiveUp(Notification n, Instant now, NotificationChannel channel, String why) {
        int attemptsAfterThis = n.getDeliveryAttempts() + 1;
        if (attemptsAfterThis >= properties.maxDeliveryAttempts()) {
            return failed(n, now, channel, why + ", attempts used up");
        }
        Instant retryAt = now.plus(backoff(attemptsAfterThis, properties.retryBaseDelay(), properties.retryMaxDelay()));
        n.scheduleRetry(now, retryAt);
        log.info("Notification id={} will be retried (channel {}, {}), attempt {} of {}", n.getId(), channel.name(), why,
                attemptsAfterThis, properties.maxDeliveryAttempts());
        return Outcome.RETRY_SCHEDULED;
    }

    /** Wait before the next try: the base delay, doubled after every failed try, never longer than the maximum. */
    public static Duration backoff(int failedAttempts, Duration base, Duration max) {
        int doublings = Math.min(Math.max(failedAttempts - 1, 0), 30);
        Duration wait = base.multipliedBy(1L << doublings);
        return wait.compareTo(max) > 0 || wait.isNegative() ? max : wait;
    }
}
