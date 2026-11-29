package com.mealrelay.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;

/** In-app message for one user. Delivery state and read state are tracked separately. */
@Entity
@Table(name = "notifications")
public class Notification extends BaseEntity {

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "recipient_user_id", nullable = false)
    private User recipient;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "donation_id")
    private FoodDonation donation;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private NotificationType type;

    @NotBlank
    @Size(max = 150)
    @Column(nullable = false, length = 150)
    private String title;

    @NotBlank
    @Size(max = 500)
    @Column(nullable = false, length = 500)
    private String message;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NotificationStatus status = NotificationStatus.PENDING;

    @Min(0)
    @Column(name = "delivery_attempts", nullable = false)
    private int deliveryAttempts;

    @Column(name = "last_attempt_at")
    private Instant lastAttemptAt;

    @Column(name = "read_at")
    private Instant readAt;

    /** When a failed delivery may be retried. Null means the notification is due now. */
    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    /** Makes a notification once-only (used by reminders). Null for ordinary event notifications. */
    @Size(max = 120)
    @Column(name = "dedupe_key", length = 120)
    private String dedupeKey;

    /** A path inside this application that the notification points to, for example {@code /donor/donations/5}. */
    @Size(max = 200)
    @Column(name = "link_path", length = 200)
    private String linkPath;

    protected Notification() {
    }

    public Notification(User recipient, NotificationType type, String title, String message) {
        this.recipient = recipient;
        this.type = type;
        this.title = title;
        this.message = message;
    }

    public User getRecipient() {
        return recipient;
    }

    public FoodDonation getDonation() {
        return donation;
    }

    public void setDonation(FoodDonation donation) {
        this.donation = donation;
    }

    public NotificationType getType() {
        return type;
    }

    public String getTitle() {
        return title;
    }

    public String getMessage() {
        return message;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public int getDeliveryAttempts() {
        return deliveryAttempts;
    }

    public Instant getLastAttemptAt() {
        return lastAttemptAt;
    }

    public Instant getReadAt() {
        return readAt;
    }

    public void markRead(Instant at) {
        this.readAt = at;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getDedupeKey() {
        return dedupeKey;
    }

    public String getLinkPath() {
        return linkPath;
    }

    public void setLinkPath(String linkPath) {
        this.linkPath = linkPath;
    }

    /** Records one delivery attempt and its outcome. */
    public void recordAttempt(NotificationStatus outcome, Instant at) {
        this.deliveryAttempts++;
        this.lastAttemptAt = at;
        this.status = outcome;
    }

    /** The delivery worked. */
    public void markDelivered(Instant at) {
        recordAttempt(NotificationStatus.DELIVERED, at);
        this.nextAttemptAt = null;
    }

    /** The delivery failed for good (a permanent error, or the attempts ran out). */
    public void markFailed(Instant at) {
        recordAttempt(NotificationStatus.FAILED, at);
        this.nextAttemptAt = null;
    }

    /** The delivery failed for a passing reason: it stays pending and is tried again at {@code retryAt}. */
    public void scheduleRetry(Instant at, Instant retryAt) {
        recordAttempt(NotificationStatus.PENDING, at);
        this.nextAttemptAt = retryAt;
    }
}
