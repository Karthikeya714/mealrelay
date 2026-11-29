package com.mealrelay.service;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.repository.FoodDonationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Scheduled expiry: donations that passed their pickup deadline without being collected become EXPIRED.
 *
 * <ul>
 *   <li><b>AVAILABLE</b> past the deadline: expires.</li>
 *   <li><b>RESERVED</b> past the deadline and not picked up: the donation expires, the reservation is closed as
 *       EXPIRED and a volunteer who has not collected the food is released. Everyone involved is notified.</li>
 *   <li><b>PICKED_UP</b> and <b>COMPLETED</b> are never touched, however late: food that was handed over stays
 *       handed over. DRAFT, CANCELLED, REJECTED and EXPIRED are not touched either.</li>
 * </ul>
 *
 * <p>Safe to repeat and to restart: all state is in the database, each donation is handled in its own transaction,
 * and the decisive step is a conditional UPDATE, so a second run (or a second server) finds nothing left to do and
 * a failure on one donation does not stop the others.
 */
@Service
public class ExpiryService {

    private static final Logger log = LoggerFactory.getLogger(ExpiryService.class);
    private static final int MAX_ROUNDS = 50;

    private final FoodDonationRepository donations;
    private final ExpiryProcessor processor;
    private final SchedulingProperties properties;
    private final Clock clock;

    public ExpiryService(FoodDonationRepository donations, ExpiryProcessor processor, SchedulingProperties properties,
                         Clock clock) {
        this.donations = donations;
        this.processor = processor;
        this.properties = properties;
        this.clock = clock;
    }

    /** @return how many donations this run expired */
    public int expireOverdue() {
        int expired = 0;
        for (int round = 0; round < MAX_ROUNDS; round++) {
            Instant now = clock.instant();
            List<Long> overdue = donations.findOverdueIds(now, ExpiryProcessor.EXPIRABLE,
                    PageRequest.of(0, properties.batchSize()));
            if (overdue.isEmpty()) {
                break;
            }
            int expiredThisRound = 0;
            for (Long id : overdue) {
                try {
                    if (processor.expireOne(id, now)) {
                        expiredThisRound++;
                    }
                } catch (RuntimeException e) {
                    log.error("Expiring donation id={} failed: {}", id, e.toString());
                }
            }
            expired += expiredThisRound;
            if (expiredThisRound == 0) {
                break; // what is left cannot be expired right now (on the road, busy); the next run tries again
            }
        }
        if (expired > 0) {
            log.info("Expiry run: {} donation(s) expired", expired);
        }
        return expired;
    }
}
