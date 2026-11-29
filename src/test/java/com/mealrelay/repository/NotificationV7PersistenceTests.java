package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationStatus;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The database rules added for Phase 7: once-only keys, safe links, new types, retry scheduling. */
class NotificationV7PersistenceTests extends PersistenceTestBase {

    private User user;

    @BeforeEach
    void createUser() {
        user = savedUser(Role.DONOR);
    }

    private int insertOnce(String key) {
        return notifications.insertOnce(user.getId(), null, NotificationType.DEADLINE_REMINDER.name(), "Soon",
                "Collect it soon.", "/recipient/reservations/1", key, now());
    }

    @Test
    void aOnceOnlyNotificationIsCreatedTheFirstTimeOnly() {
        assertThat(insertOnce("reminder:1:1")).isEqualTo(1);
        assertThat(insertOnce("reminder:1:1")).isZero();
        assertThat(insertOnce("reminder:1:2")).isEqualTo(1);

        em.clear();
        assertThat(notifications.findByRecipientIdAndReadAtIsNull(user.getId())).hasSize(2);
    }

    @Test
    void theCreatedRowHasTheExpectedDefaults() {
        insertOnce("reminder:5:5");
        em.clear();

        Notification n = notifications.findByRecipientIdAndReadAtIsNull(user.getId()).get(0);

        assertThat(n.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(n.getDeliveryAttempts()).isZero();
        assertThat(n.getDedupeKey()).isEqualTo("reminder:5:5");
        assertThat(n.getLinkPath()).isEqualTo("/recipient/reservations/1");
        assertThat(n.getNextAttemptAt()).isNull();
    }

    @Test
    void ordinaryNotificationsMayShareNoKeyAtAll() {
        notifications.saveAndFlush(new Notification(user, NotificationType.PICKUP_ASSIGNED, "A", "a"));
        notifications.saveAndFlush(new Notification(user, NotificationType.PICKUP_ASSIGNED, "A", "a"));

        assertThat(notifications.countByRecipientIdAndReadAtIsNull(user.getId())).isEqualTo(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.example/", "//evil.example/x", "javascript:alert(1)", "donor/home"})
    void aLinkMustStayInsideTheSite(String bad) {
        assertConstraintViolated("ck_notifications_link_path", () -> jdbc.update(
                "INSERT INTO notifications (recipient_user_id, type, title, message, link_path) "
                        + "VALUES (?, 'PICKUP_ASSIGNED', 't', 'm', ?)", user.getId(), bad));
    }

    @Test
    void aLinkInsideTheSiteIsAccepted() {
        jdbc.update("INSERT INTO notifications (recipient_user_id, type, title, message, link_path) "
                + "VALUES (?, 'PICKUP_ASSIGNED', 't', 'm', '/donor/home')", user.getId());

        assertThat(notifications.countByRecipientIdAndReadAtIsNull(user.getId())).isEqualTo(1);
    }

    @Test
    void theNewEventTypesAreAccepted() {
        for (NotificationType type : NotificationType.values()) {
            notifications.saveAndFlush(new Notification(user, type, "t", "m"));
        }

        assertThat(notifications.countByRecipientIdAndReadAtIsNull(user.getId())).isEqualTo(NotificationType.values().length);
    }

    @Test
    void aRetryIsStoredWithItsNextAttemptTime() {
        Notification n = notifications.saveAndFlush(new Notification(user, NotificationType.PICKUP_ASSIGNED, "t", "m"));
        var at = now();

        n.scheduleRetry(at, at.plus(30, ChronoUnit.SECONDS));
        notifications.saveAndFlush(n);
        em.clear();

        Notification loaded = notifications.findById(n.getId()).orElseThrow();
        assertThat(loaded.getStatus()).isEqualTo(NotificationStatus.PENDING);
        assertThat(loaded.getDeliveryAttempts()).isEqualTo(1);
        assertThat(loaded.getNextAttemptAt()).isEqualTo(at.plus(30, ChronoUnit.SECONDS));
        assertThat(notifications.findDueIds(at, NotificationStatus.PENDING, org.springframework.data.domain.PageRequest.of(0, 10)))
                .as("not due yet").doesNotContain(n.getId());
        assertThat(notifications.findDueIds(at.plus(31, ChronoUnit.SECONDS), NotificationStatus.PENDING,
                org.springframework.data.domain.PageRequest.of(0, 10))).contains(n.getId());
    }

    @Test
    void markReadOnlyAffectsTheOwnersUnreadNotifications() {
        Notification mine = notifications.saveAndFlush(new Notification(user, NotificationType.PICKUP_ASSIGNED, "t", "m"));
        User other = savedUser(Role.DONOR);
        em.clear();

        assertThat(notifications.markRead(mine.getId(), other.getId(), now())).isZero();
        assertThat(notifications.markRead(mine.getId(), user.getId(), now())).isEqualTo(1);
        assertThat(notifications.markRead(mine.getId(), user.getId(), now())).isZero();
    }

    @Test
    void theMigrationsRanUpToVersion7() {
        assertThat(jdbc.queryForList("SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank",
                String.class)).containsSequence("1", "2", "3", "4", "5", "6", "7");
    }
}
