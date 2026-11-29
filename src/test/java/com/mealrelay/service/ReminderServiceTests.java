package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.TestRoles;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Deadline reminders: who gets them, when, and that they are never repeated. */
class ReminderServiceTests extends NotificationTestBase {

    @Autowired
    private ReminderService reminders;

    /** The food's deadline is three hours away; the reminder window is one hour. */
    private void intoTheReminderWindow() {
        clock.advance(Duration.ofMinutes(125));
    }

    private List<Notification> remindersFor(User user) {
        return notificationsOf(user, NotificationType.DEADLINE_REMINDER);
    }

    @Test
    void noReminderWhileTheDeadlineIsStillFarAway() {
        Reserved r = reserved();

        assertThat(reminders.sendDueReminders()).isZero();

        assertThat(remindersFor(r.recipient())).isEmpty();
    }

    @Test
    void theRecipientOrganizationIsRemindedWithinTheWindow() {
        Reserved r = reserved();
        User colleague = colleagueOf(r.recipient());
        intoTheReminderWindow();

        int created = reminders.sendDueReminders();

        assertThat(created).isEqualTo(2);
        List<Notification> mine = remindersFor(r.recipient());
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).getMessage()).contains("Collect").contains("Donation");
        assertThat(mine.get(0).getLinkPath()).isEqualTo("/recipient/reservations/" + r.reservationId());
        assertThat(mine.get(0).getDedupeKey()).isEqualTo("reminder:" + r.reservationId() + ":" + r.recipient().getId());
        assertThat(remindersFor(colleague)).hasSize(1);
        assertThat(remindersFor(donor)).as("the donor is not reminded").isEmpty();
    }

    @Test
    void theAssignedVolunteerIsRemindedToo() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long assignmentId = accept(volunteer, r);
        intoTheReminderWindow();

        reminders.sendDueReminders();

        List<Notification> forVolunteer = remindersFor(volunteer);
        assertThat(forVolunteer).hasSize(1);
        assertThat(forVolunteer.get(0).getLinkPath()).isEqualTo("/volunteer/assignments/" + assignmentId);
    }

    @Test
    void aVolunteerWhoAlreadyCollectedNeedsNoReminder() {
        Reserved r = reserved();
        User volunteer = volunteer();
        Long id = accept(volunteer, r);
        TestRoles.run("VOLUNTEER", () -> pickupService.markPickedUp(volunteer.getId(), id));
        intoTheReminderWindow();

        assertThat(reminders.sendDueReminders()).isZero();

        assertThat(remindersFor(volunteer)).isEmpty();
        assertThat(remindersFor(r.recipient())).isEmpty();
    }

    @Test
    void runningItAgainCreatesNoSecondReminder() {
        Reserved r = reserved();
        intoTheReminderWindow();
        reminders.sendDueReminders();

        assertThat(reminders.sendDueReminders()).isZero();
        assertThat(reminders.sendDueReminders()).isZero();

        assertThat(remindersFor(r.recipient())).hasSize(1);
    }

    @Test
    void aVolunteerWhoAcceptsAfterTheFirstReminderStillGetsOne() {
        Reserved r = reserved();
        intoTheReminderWindow();
        reminders.sendDueReminders();
        User volunteer = volunteer();
        accept(volunteer, r);

        int created = reminders.sendDueReminders();

        assertThat(created).isEqualTo(1);
        assertThat(remindersFor(volunteer)).hasSize(1);
        assertThat(remindersFor(r.recipient())).hasSize(1);
    }

    @Test
    void noReminderAfterTheDeadlineHasPassed() {
        Reserved r = reserved();
        clock.advance(Duration.ofHours(4));

        assertThat(reminders.sendDueReminders()).isZero();

        assertThat(remindersFor(r.recipient())).isEmpty();
    }

    @Test
    void noReminderForReleasedReservations() {
        Reserved r = reserved();
        TestRoles.run("RECIPIENT", () -> reservationService.cancel(r.recipient().getId(), r.reservationId(), "changed"));
        intoTheReminderWindow();

        assertThat(reminders.sendDueReminders()).isZero();
    }

    @Test
    void theWindowIsTheConfiguredLeadTime() {
        Reserved r = reserved();
        // 61 minutes before the deadline: outside the one-hour window; 59 minutes before: inside
        Instant deadline = Instant.now().plus(3, ChronoUnit.HOURS);
        clock.set(deadline.minus(61, ChronoUnit.MINUTES));
        assertThat(reminders.sendDueReminders()).isZero();

        clock.set(deadline.minus(59, ChronoUnit.MINUTES));
        assertThat(reminders.sendDueReminders()).isEqualTo(1);
        assertThat(remindersFor(r.recipient())).hasSize(1);
    }

    @Test
    void manyReservationsAreAllRemindedNotJustTheFirstBatch() {
        User recipient = saveRecipient(VerificationStatus.VERIFIED);
        for (int i = 0; i < 5; i++) {
            reservedBy(recipient);
        }
        intoTheReminderWindow();

        assertThat(reminders.sendDueReminders()).isEqualTo(5);
        assertThat(remindersFor(recipient)).hasSize(5);
    }

    @Test
    void reminderTextShowsTheDeadlineInTheConfiguredTimeZone() {
        Reserved r = reserved();
        intoTheReminderWindow();

        reminders.sendDueReminders();

        String message = remindersFor(r.recipient()).get(0).getMessage();
        assertThat(message).contains("(" + appProperties.timeZone().getId() + ")").contains("before");
    }
}
