package com.mealrelay.service.notification;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.repository.NotificationRepository;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Finds the notifications that are waiting to be delivered and due, and hands each to the
 * {@link NotificationDeliveryWorker}. Everything it needs is in the database (status, attempts, the time of the next
 * try), so it keeps no memory between runs: after a restart it simply carries on. Running it twice, or on two
 * servers, does no harm.
 */
@Service
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
    private static final int MAX_ROUNDS = 20;

    /** How many notifications ended up in each state in one run. */
    public record Result(int delivered, int retryScheduled, int failed, int skipped) {
        public int total() {
            return delivered + retryScheduled + failed + skipped;
        }
    }

    private final NotificationRepository notifications;
    private final NotificationDeliveryWorker worker;
    private final SchedulingProperties properties;
    private final Clock clock;

    public NotificationDispatcher(NotificationRepository notifications, NotificationDeliveryWorker worker,
                                  SchedulingProperties properties, Clock clock) {
        this.notifications = notifications;
        this.worker = worker;
        this.properties = properties;
        this.clock = clock;
    }

    public Result dispatchDue() {
        int delivered = 0;
        int retried = 0;
        int failed = 0;
        int skipped = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<Long> due = notifications.findDueIds(clock.instant(), NotificationStatus.PENDING,
                    PageRequest.of(0, properties.batchSize()));
            if (due.isEmpty()) {
                break;
            }
            int progressed = 0;
            for (Long id : due) {
                try {
                    switch (worker.deliver(id, clock.instant())) {
                        case DELIVERED -> {
                            delivered++;
                            progressed++;
                        }
                        case RETRY_SCHEDULED -> {
                            retried++;
                            progressed++;
                        }
                        case FAILED -> {
                            failed++;
                            progressed++;
                        }
                        case SKIPPED -> skipped++;
                    }
                } catch (RuntimeException e) {
                    // one notification must never stop the others; it is picked up again by the next run
                    log.error("Delivering notification id={} threw {}", id, e.toString());
                }
            }
            if (progressed == 0) {
                break; // everything left is held by another worker, so do not spin
            }
        }
        if (delivered + retried + failed > 0) {
            log.info("Notifications: {} delivered, {} to retry, {} failed", delivered, retried, failed);
        }
        return new Result(delivered, retried, failed, skipped);
    }
}
