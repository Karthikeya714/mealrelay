package com.mealrelay.service;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.ReservationStatus;
import com.mealrelay.repository.DonationReservationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Deadline reminders: when reserved food is within the reminder window (default one hour) of its pickup deadline and
 * has not been collected, the recipient organization's users and the assigned volunteer are reminded.
 *
 * <p>Once per person per reservation: each reminder has a unique key ({@code reminder:<reservation>:<user>}) and is
 * created with {@code INSERT ... ON CONFLICT DO NOTHING}, so running this every minute, twice at once, or after a
 * restart never repeats a reminder. A volunteer who accepts the pickup later still gets their own reminder.
 */
@Service
public class ReminderService {

    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);
    private static final int MAX_PAGES = 100;

    private final DonationReservationRepository reservations;
    private final ReminderProcessor processor;
    private final SchedulingProperties properties;
    private final Clock clock;

    public ReminderService(DonationReservationRepository reservations, ReminderProcessor processor,
                           SchedulingProperties properties, Clock clock) {
        this.reservations = reservations;
        this.processor = processor;
        this.properties = properties;
        this.clock = clock;
    }

    /** @return how many reminders were created by this run */
    public int sendDueReminders() {
        Instant now = clock.instant();
        Instant until = now.plus(properties.reminderLead());
        int created = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            List<Long> candidates = reservations.findReminderCandidateIds(now, until, ReservationStatus.ACTIVE,
                    DonationStatus.RESERVED, PageRequest.of(page, properties.batchSize()));
            for (Long reservationId : candidates) {
                try {
                    created += processor.remindOne(reservationId, now, until);
                } catch (RuntimeException e) {
                    log.error("Reminding for reservation id={} failed: {}", reservationId, e.toString());
                }
            }
            if (candidates.size() < properties.batchSize()) {
                break;
            }
        }
        if (created > 0) {
            log.info("Reminder run: {} reminder(s) created", created);
        }
        return created;
    }
}
