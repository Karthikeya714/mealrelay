package com.mealrelay.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.config.SchedulingProperties;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.service.notification.NotificationDeliveryWorker;
import com.mealrelay.service.notification.NotificationDeliveryWorker.Outcome;
import com.mealrelay.service.notification.NotificationDispatcher;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** Delivery bookkeeping: status, attempts, retries with a growing wait, and giving up. Time is moved by the test. */
@Import(NotificationDispatchTests.FakeChannelConfig.class)
class NotificationDispatchTests extends NotificationTestBase {

    @TestConfiguration
    static class FakeChannelConfig {
        @Bean
        FakeChannel fakeChannel() {
            return new FakeChannel();
        }
    }

    @Autowired
    private NotificationDispatcher dispatcher;
    @Autowired
    private NotificationDeliveryWorker worker;
    @Autowired
    private FakeChannel channel;
    @Autowired
    private SchedulingProperties properties;

    private User user;

    @BeforeEach
    void resetChannel() {
        channel.reset();
        user = saveUser(Role.DONOR);
    }

    private Notification pending(String title) {
        return notificationRepository.saveAndFlush(
                new Notification(user, NotificationType.PICKUP_ASSIGNED, title, "Something happened."));
    }

    private Notification reload(Notification n) {
        notificationRepository.flush();
        entityManager.clear();
        return notificationRepository.findById(n.getId()).orElseThrow();
    }

    // ---------- success ----------

    @Test
    void aNotificationIsDeliveredAndTheAttemptIsRecorded() {
        Notification n = pending("Hello");

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.delivered()).isEqualTo(1);
        Notification done = reload(n);
        assertThat(done.getStatus()).isEqualTo(NotificationStatus.DELIVERED);
        assertThat(done.getDeliveryAttempts()).isEqualTo(1);
        assertThat(done.getLastAttemptAt()).isEqualTo(clock.instant());
        assertThat(done.getNextAttemptAt()).isNull();
        assertThat(channel.callsFor(n.getId())).isEqualTo(1);
    }

    @Test
    void aDeliveredNotificationIsNeverSentAgain() {
        Notification n = pending("Hello");
        dispatcher.dispatchDue();

        NotificationDispatcher.Result again = dispatcher.dispatchDue();

        assertThat(again.total()).isZero();
        assertThat(channel.callsFor(n.getId())).isEqualTo(1);
        assertThat(reload(n).getDeliveryAttempts()).isEqualTo(1);
    }

    @Test
    void readingANotificationDoesNotDependOnItsDeliveryStatus() {
        Notification n = pending("Visible at once");

        // not dispatched yet, still PENDING, but the person can already see it
        assertThat(notificationsOf(user)).extracting(Notification::getId).contains(n.getId());
        assertThat(notificationsOf(user).get(0).getStatus()).isEqualTo(NotificationStatus.PENDING);
    }

    // ---------- transient failures ----------

    @Test
    void aTransientFailureKeepsItPendingAndSchedulesARetry() {
        Notification n = pending("Retry me");
        channel.failTransiently(1);

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.retryScheduled()).isEqualTo(1);
        Notification retrying = reload(n);
        assertThat(retrying.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(retrying.getDeliveryAttempts()).isEqualTo(1);
        assertThat(retrying.getNextAttemptAt()).isEqualTo(clock.instant().plus(properties.retryBaseDelay()));
    }

    @Test
    void itIsNotRetriedBeforeItIsDue() {
        Notification n = pending("Wait for it");
        channel.failTransiently(1);
        dispatcher.dispatchDue();

        clock.advance(properties.retryBaseDelay().minusSeconds(1));
        NotificationDispatcher.Result early = dispatcher.dispatchDue();

        assertThat(early.total()).isZero();
        assertThat(channel.callsFor(n.getId())).isEqualTo(1);
    }

    @Test
    void itIsRetriedWhenDueAndThenDelivered() {
        Notification n = pending("Second time lucky");
        channel.failTransiently(1);
        dispatcher.dispatchDue();

        clock.advance(properties.retryBaseDelay());
        NotificationDispatcher.Result retry = dispatcher.dispatchDue();

        assertThat(retry.delivered()).isEqualTo(1);
        Notification done = reload(n);
        assertThat(done.getStatus()).isEqualTo(NotificationStatus.DELIVERED);
        assertThat(done.getDeliveryAttempts()).isEqualTo(2);
        assertThat(done.getNextAttemptAt()).isNull();
        assertThat(channel.callsFor(n.getId())).isEqualTo(2);
    }

    @Test
    void theWaitDoublesAfterEveryFailure() {
        Notification n = pending("Back off");
        channel.failTransiently(10);
        Duration base = properties.retryBaseDelay();

        dispatcher.dispatchDue();
        assertThat(reload(n).getNextAttemptAt()).isEqualTo(clock.instant().plus(base));
        clock.advance(base);
        dispatcher.dispatchDue();
        assertThat(reload(n).getNextAttemptAt()).isEqualTo(clock.instant().plus(base.multipliedBy(2)));
        clock.advance(base.multipliedBy(2));
        dispatcher.dispatchDue();
        assertThat(reload(n).getNextAttemptAt()).isEqualTo(clock.instant().plus(base.multipliedBy(4)));
    }

    @Test
    void afterTheLastAllowedAttemptItIsMarkedFailedAndLeftAlone() {
        Notification n = pending("Never works");
        channel.failTransiently(1000);

        for (int attempt = 1; attempt <= properties.maxDeliveryAttempts(); attempt++) {
            dispatcher.dispatchDue();
            clock.advance(properties.retryMaxDelay().plusSeconds(1));
        }

        Notification failed = reload(n);
        assertThat(failed.getStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(failed.getDeliveryAttempts()).isEqualTo(properties.maxDeliveryAttempts());
        assertThat(failed.getNextAttemptAt()).isNull();
        int calls = channel.callsFor(n.getId());

        clock.advance(Duration.ofDays(1));
        assertThat(dispatcher.dispatchDue().total()).isZero();
        assertThat(channel.callsFor(n.getId())).isEqualTo(calls);
    }

    @Test
    void anUnexpectedErrorInAChannelIsTreatedAsPassing() {
        Notification n = pending("Oops");
        channel.throwUnexpectedErrors();

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.retryScheduled()).isEqualTo(1);
        assertThat(reload(n).getStatus()).isEqualTo(NotificationStatus.PENDING);
    }

    // ---------- permanent failures ----------

    @Test
    void aPermanentFailureIsFinalAtOnce() {
        Notification n = pending("Bad address");
        channel.failPermanently();

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.failed()).isEqualTo(1);
        Notification failed = reload(n);
        assertThat(failed.getStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(failed.getDeliveryAttempts()).isEqualTo(1);
        clock.advance(Duration.ofDays(1));
        assertThat(dispatcher.dispatchDue().total()).isZero();
    }

    // ---------- isolation and safety ----------

    @Test
    void oneFailingNotificationDoesNotStopTheOthers() {
        Notification bad = pending("First");
        Notification good = pending("Second");
        channel.failTransiently(1); // the first call fails, the next works

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.retryScheduled()).isEqualTo(1);
        assertThat(result.delivered()).isEqualTo(1);
        assertThat(reload(bad).getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(reload(good).getStatus()).isEqualTo(NotificationStatus.DELIVERED);
    }

    @Test
    void aBatchLargerThanTheBatchSizeIsFullyProcessed() {
        for (int i = 0; i < 250; i++) {
            pending("Bulk " + i);
        }

        NotificationDispatcher.Result result = dispatcher.dispatchDue();

        assertThat(result.delivered()).isEqualTo(250);
        assertThat(notificationRepository.findDueIds(clock.instant(), NotificationStatus.PENDING,
                org.springframework.data.domain.PageRequest.of(0, 10))).isEmpty();
    }

    @Test
    void theWorkerSkipsWhatIsNotPendingOrNotDue() {
        Notification delivered = pending("Done");
        dispatcher.dispatchDue();
        Notification retrying = pending("Later");
        channel.failTransiently(1);
        dispatcher.dispatchDue();

        assertThat(worker.deliver(delivered.getId(), clock.instant())).isEqualTo(Outcome.SKIPPED);
        assertThat(worker.deliver(retrying.getId(), clock.instant())).isEqualTo(Outcome.SKIPPED);
        assertThat(worker.deliver(999_999_999L, clock.instant())).isEqualTo(Outcome.SKIPPED);
    }

    @Test
    void aRestartLosesNothingBecauseEverythingIsInTheDatabase() {
        Notification n = pending("Survives restarts");
        channel.failTransiently(1);
        dispatcher.dispatchDue();
        entityManager.clear(); // nothing remembered in memory

        clock.advance(properties.retryBaseDelay());
        // a "new" dispatcher run finds it from the stored next-attempt time alone
        assertThat(dispatcher.dispatchDue().delivered()).isEqualTo(1);
        assertThat(reload(n).getDeliveryAttempts()).isEqualTo(2);
    }

    // ---------- the wait calculation ----------

    @Test
    void theBackoffDoublesAndIsCapped() {
        Duration base = Duration.ofSeconds(30);
        Duration max = Duration.ofMinutes(10);

        assertThat(NotificationDeliveryWorker.backoff(1, base, max)).isEqualTo(Duration.ofSeconds(30));
        assertThat(NotificationDeliveryWorker.backoff(2, base, max)).isEqualTo(Duration.ofSeconds(60));
        assertThat(NotificationDeliveryWorker.backoff(3, base, max)).isEqualTo(Duration.ofSeconds(120));
        assertThat(NotificationDeliveryWorker.backoff(6, base, max)).isEqualTo(Duration.ofMinutes(10));
        assertThat(NotificationDeliveryWorker.backoff(100, base, max)).isEqualTo(Duration.ofMinutes(10));
        assertThat(NotificationDeliveryWorker.backoff(0, base, max)).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aFailedDeliveryDoesNotChangeWhatThePersonSees() {
        Notification n = pending("Still readable");
        channel.failPermanently();
        dispatcher.dispatchDue();

        List<Notification> visible = notificationsOf(user);

        assertThat(visible).extracting(Notification::getId).contains(n.getId());
        assertThat(visible.get(0).getStatus()).isEqualTo(NotificationStatus.FAILED);
        assertThat(Instant.now()).isNotNull();
    }
}
