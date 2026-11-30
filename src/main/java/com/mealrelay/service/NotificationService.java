package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.NotificationView;
import com.mealrelay.entity.DonationReservation;
import com.mealrelay.entity.FoodDonation;
import com.mealrelay.entity.Notification;
import com.mealrelay.entity.NotificationType;
import com.mealrelay.entity.Organization;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.FoodDonationRepository;
import com.mealrelay.repository.NotificationRepository;
import com.mealrelay.repository.UserRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the in-app notifications for important events, and runs the notification center.
 *
 * <p>Event notifications are written <b>in the same database transaction</b> as the event itself (a reservation, a
 * pickup step, an expiry): they exist if and only if the event happened. Who is told what is decided here, in one
 * place; see docs/notifications.md. The person who caused an event is never notified about it. Notifications carry
 * the donation title and organization names, never addresses, phone numbers, reasons typed by users or tokens.
 *
 * <p>Delivery bookkeeping (status, attempts, retries) is done later by {@code NotificationDispatcher}. In-app
 * notifications are visible in the notification center as soon as they exist, whatever their delivery status.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    private static final int MAX_TITLE = 150;
    private static final int MAX_MESSAGE = 500;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("dd MMM HH:mm");

    private final NotificationRepository notifications;
    private final UserRepository users;
    private final FoodDonationRepository donations;
    private final Clock clock;
    private final ZoneId zone;

    public NotificationService(NotificationRepository notifications, UserRepository users,
                               FoodDonationRepository donations, Clock clock, AppProperties properties) {
        this.notifications = notifications;
        this.users = users;
        this.donations = donations;
        this.clock = clock;
        this.zone = properties.timeZone();
    }

    /**
     * What an event is about, as plain values. Built <i>before</i> a conditional UPDATE clears the persistence
     * context, so no lazy field is touched afterwards.
     */
    public record Subject(Long donationId, String donationTitle, Long donorId, Long reservationId,
                          Long recipientOrganizationId, String recipientOrganizationName, Long assignmentId,
                          Long volunteerId, String volunteerName) {

        /** @param assignment may be null when the event has no pickup yet */
        public static Subject of(DonationReservation reservation, PickupAssignment assignment) {
            FoodDonation donation = reservation.getDonation();
            Organization recipient = reservation.getRecipientOrganization();
            User volunteer = assignment == null ? null : assignment.getVolunteer();
            return new Subject(donation.getId(), donation.getTitle(), donation.getDonor().getId(), reservation.getId(),
                    recipient.getId(), recipient.getName(), assignment == null ? null : assignment.getId(),
                    volunteer == null ? null : volunteer.getId(), volunteer == null ? null : volunteer.getDisplayName());
        }

        /** The same subject with the pickup details of {@code assignment}. */
        public Subject withAssignment(PickupAssignment assignment) {
            User volunteer = assignment.getVolunteer();
            return new Subject(donationId, donationTitle, donorId, reservationId, recipientOrganizationId,
                    recipientOrganizationName, assignment.getId(), volunteer == null ? null : volunteer.getId(),
                    volunteer == null ? null : volunteer.getDisplayName());
        }
    }

    // ---------- events ----------

    /** A recipient organization reserved the donation. The donor is told. */
    @Transactional
    public void reservationCreated(Subject s, Long actorId) {
        toDonor(s, actorId, NotificationType.DONATION_RESERVED, "Your donation was reserved",
                s.recipientOrganizationName() + " reserved " + q(s.donationTitle()) + ".");
    }

    /**
     * A reservation was released. The other side is told: the donor if the recipient released it, the recipient
     * organization if the donor or an admin did. A volunteer whose pickup was cancelled with it is told too.
     */
    @Transactional
    public void reservationReleased(Subject s, Long actorId, Role actorRole, boolean expiredOnRelease,
                                    boolean pickupCancelled) {
        String outcome = expiredOnRelease ? " Its pickup deadline has passed, so it has expired."
                : " It is available to other organizations again.";
        if (actorRole == Role.RECIPIENT) {
            toDonor(s, actorId, NotificationType.RESERVATION_RELEASED, "A reservation was released",
                    s.recipientOrganizationName() + " released its reservation of " + q(s.donationTitle()) + "." + outcome);
        } else {
            toRecipientOrganization(s, actorId, NotificationType.RESERVATION_RELEASED, "A reservation was released",
                    "The " + (actorRole == Role.ADMIN ? "administrator" : "donor") + " released your reservation of "
                            + q(s.donationTitle()) + "." + outcome);
            if (actorRole == Role.ADMIN) {
                // the donor did not do this, so they are told too: their food is available again
                toDonor(s, actorId, NotificationType.RESERVATION_RELEASED, "A reservation was released",
                        "An administrator released the reservation of " + q(s.donationTitle()) + " by "
                                + s.recipientOrganizationName() + "." + outcome);
            }
        }
        if (pickupCancelled) {
            toVolunteer(s, actorId, NotificationType.PICKUP_CANCELLED, "Your pickup was cancelled",
                    "The reservation of " + q(s.donationTitle()) + " was released, so you no longer need to collect it.");
        }
    }

    /** A volunteer accepted a pickup, or the recipient decided to collect the food itself. */
    @Transactional
    public void pickupAssigned(Subject s, Long actorId, boolean selfCollection) {
        String who = selfCollection ? s.recipientOrganizationName() + " will collect it themselves"
                : s.volunteerName() + " will collect it";
        String message = who + ": " + q(s.donationTitle()) + ".";
        toDonor(s, actorId, NotificationType.PICKUP_ASSIGNED, "A pickup was arranged", message);
        if (!selfCollection) {
            toRecipientOrganization(s, actorId, NotificationType.PICKUP_ASSIGNED, "A volunteer is collecting your food", message);
        }
    }

    /** The food was collected from the donor and is on its way. */
    @Transactional
    public void pickedUp(Subject s, Long actorId) {
        String by = s.volunteerName() != null ? s.volunteerName() : s.recipientOrganizationName();
        String message = q(s.donationTitle()) + " was picked up by " + by + " and is on its way.";
        toDonor(s, actorId, NotificationType.DONATION_PICKED_UP, "Your donation was picked up", message);
        toRecipientOrganization(s, actorId, NotificationType.DONATION_PICKED_UP, "Your food is on its way", message);
    }

    /**
     * An assignment was cancelled before pickup. If the volunteer withdrew, the donor and the recipient are told it
     * is back on the board; if someone else removed the volunteer, the volunteer is told.
     */
    @Transactional
    public void pickupCancelled(Subject s, Long actorId, Role actorRole) {
        if (actorRole == Role.VOLUNTEER) {
            String message = s.volunteerName() + " can no longer collect " + q(s.donationTitle())
                    + ". It is back on the volunteers' board.";
            toDonor(s, actorId, NotificationType.PICKUP_CANCELLED, "A volunteer withdrew", message);
            toRecipientOrganization(s, actorId, NotificationType.PICKUP_CANCELLED, "A volunteer withdrew", message);
        } else {
            toVolunteer(s, actorId, NotificationType.PICKUP_CANCELLED, "Your pickup was cancelled",
                    "Your pickup of " + q(s.donationTitle()) + " was cancelled.");
        }
    }

    /** A pickup or delivery failed. Everyone involved, except the person who reported it, is told. */
    @Transactional
    public void pickupFailed(Subject s, Long actorId, boolean afterPickup) {
        String message = afterPickup
                ? "The delivery of " + q(s.donationTitle()) + " failed after it was collected, so the reservation is closed."
                : "The pickup of " + q(s.donationTitle()) + " failed. It is back on the volunteers' board.";
        toDonor(s, actorId, NotificationType.PICKUP_FAILED, "A pickup failed", message);
        toRecipientOrganization(s, actorId, NotificationType.PICKUP_FAILED, "A pickup failed", message);
        toVolunteer(s, actorId, NotificationType.PICKUP_FAILED, "A pickup failed", message);
    }

    /** The receiving organization confirmed the delivery. The donor, the volunteer and colleagues are told. */
    @Transactional
    public void delivered(Subject s, Long actorId, BigDecimal received, String unitLabel) {
        String message = q(s.donationTitle()) + " was delivered to " + s.recipientOrganizationName() + ". Received: "
                + received.stripTrailingZeros().toPlainString() + " " + unitLabel + ".";
        toDonor(s, actorId, NotificationType.DONATION_DELIVERED, "Your donation was delivered", message);
        toVolunteer(s, actorId, NotificationType.DONATION_DELIVERED, "Delivery confirmed. Thank you!", message);
        toRecipientOrganization(s, actorId, NotificationType.DONATION_DELIVERED, "Delivery confirmed", message);
    }

    /** A donation passed its pickup deadline without being collected. Everyone who held a stake is told. */
    @Transactional
    public void donationExpired(Subject s) {
        toDonor(s, null, NotificationType.DONATION_EXPIRED, "Your donation expired",
                q(s.donationTitle()) + " passed its pickup deadline without being collected.");
        if (s.reservationId() != null) {
            toRecipientOrganization(s, null, NotificationType.DONATION_EXPIRED, "Your reservation expired",
                    "The pickup deadline of " + q(s.donationTitle()) + " passed before it was collected, so the reservation ended.");
            toVolunteer(s, null, NotificationType.DONATION_EXPIRED, "Your pickup expired",
                    "The pickup deadline of " + q(s.donationTitle()) + " passed, so the pickup was cancelled.");
        }
    }

    /**
     * An administrator decided about an organization. Every enabled user of the organization is told, with the
     * administrator's reason for a rejection or a suspension (it is meant for them).
     */
    @Transactional
    public void organizationStatusChanged(Long organizationId, String organizationName, com.mealrelay.entity.VerificationStatus status,
                                          String reason) {
        String title;
        String message;
        switch (status) {
            case VERIFIED -> {
                title = "Your organization is verified";
                message = organizationName + " is verified. You can now find and reserve donations.";
            }
            case REJECTED -> {
                title = "Your organization was not verified";
                message = organizationName + " was not verified." + reasonSuffix(reason);
            }
            case SUSPENDED -> {
                title = "Your organization was suspended";
                message = organizationName + " was suspended. Its reservations were released." + reasonSuffix(reason);
            }
            default -> {
                title = "Your organization's status changed";
                message = organizationName + " is now " + status.name().toLowerCase() + ".";
            }
        }
        for (Long userId : organizationUserIds(organizationId)) {
            send(userId, null, NotificationType.ORGANIZATION_STATUS_CHANGED, title, message, null, "/recipient/home");
        }
    }

    /** Someone filed a complaint. Every enabled administrator is told. */
    @Transactional
    public void complaintFiled(Long complaintId, String donationTitle, com.mealrelay.entity.ComplaintCategory category, Long reporterId) {
        String message = "A complaint about " + q(donationTitle) + " was filed (" + category.getLabel().toLowerCase() + ").";
        for (User admin : users.findByRoleAndEnabledTrue(Role.ADMIN)) {
            send(admin.getId(), reporterId, NotificationType.COMPLAINT_FILED, "New complaint to review", message, null,
                    "/admin/complaints/" + complaintId);
        }
    }

    /** An administrator moved a complaint forward. The person who filed it is told, with the administrator's note. */
    @Transactional
    public void complaintUpdated(Long complaintId, Long reporterId, com.mealrelay.entity.ComplaintStatus status,
                                 String donationTitle, String note) {
        String message = "Your complaint about " + q(donationTitle) + " is now " + status.getLabel().toLowerCase() + "."
                + (note == null || note.isBlank() ? "" : " " + note.trim());
        send(reporterId, null, NotificationType.COMPLAINT_UPDATED, "Your complaint was updated", message, null, "/complaints");
    }

    private static String reasonSuffix(String reason) {
        return reason == null || reason.isBlank() ? "" : " Reason: " + reason.trim();
    }

    /**
     * Reminds the recipient organization and the assigned volunteer that reserved food must be collected soon.
     * Each person is reminded once per reservation, however often this is called.
     *
     * @return how many reminders were created now
     */
    @Transactional
    public int deadlineReminder(Subject s, Instant deadline) {
        String when = TIME.format(LocalDateTime.ofInstant(deadline, zone));
        String title = "Pickup deadline is close";
        String message = "Collect " + q(s.donationTitle()) + " before " + when + " (" + zone.getId() + "), after that it expires.";
        int created = 0;
        Set<Long> people = new LinkedHashSet<>(organizationUserIds(s.recipientOrganizationId()));
        for (Long userId : people) {
            created += once("reminder:" + s.reservationId() + ":" + userId, userId, title, message, s.donationId(),
                    recipientLink(s));
        }
        if (s.volunteerId() != null) {
            created += once("reminder:" + s.reservationId() + ":" + s.volunteerId(), s.volunteerId(), title, message,
                    s.donationId(), volunteerLink(s));
        }
        return created;
    }

    // ---------- the notification center ----------

    /** The user's notifications, newest first. */
    @Transactional(readOnly = true)
    public Page<NotificationView> list(Long userId, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 50),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return notifications.findByRecipientId(userId, request).map(this::toView);
    }

    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return notifications.countByRecipientIdAndReadAtIsNull(userId);
    }

    /**
     * Marks one of the user's own notifications as read. Marking it twice is harmless.
     *
     * @throws ResourceNotFoundException if it does not exist or belongs to someone else (the two look the same)
     */
    @Transactional
    public void markRead(Long userId, Long notificationId) {
        int changed = notifications.markRead(notificationId, userId, clock.instant());
        if (changed == 0 && !notifications.existsByIdAndRecipientId(notificationId, userId)) {
            throw new ResourceNotFoundException("Notification not found");
        }
    }

    /** @return how many were marked */
    @Transactional
    public int markAllRead(Long userId) {
        return notifications.markAllRead(userId, clock.instant());
    }

    // ---------- helpers ----------

    private NotificationView toView(Notification n) {
        return new NotificationView(n.getId(), n.getType(), n.getTitle(), n.getMessage(),
                LocalDateTime.ofInstant(n.getCreatedAt(), zone), n.getReadAt() != null, n.getLinkPath(), n.getStatus());
    }

    private void toDonor(Subject s, Long exceptUserId, NotificationType type, String title, String message) {
        send(s.donorId(), exceptUserId, type, title, message, s.donationId(), donorLink(s));
    }

    private void toRecipientOrganization(Subject s, Long exceptUserId, NotificationType type, String title, String message) {
        for (Long userId : organizationUserIds(s.recipientOrganizationId())) {
            send(userId, exceptUserId, type, title, message, s.donationId(), recipientLink(s));
        }
    }

    private void toVolunteer(Subject s, Long exceptUserId, NotificationType type, String title, String message) {
        if (s.volunteerId() != null) {
            send(s.volunteerId(), exceptUserId, type, title, message, s.donationId(), volunteerLink(s));
        }
    }

    private List<Long> organizationUserIds(Long organizationId) {
        if (organizationId == null) {
            return List.of();
        }
        return users.findByOrganizationIdIn(List.of(organizationId)).stream()
                .filter(User::isEnabled).filter(u -> u.getRole() == Role.RECIPIENT).map(User::getId).toList();
    }

    private void send(Long userId, Long exceptUserId, NotificationType type, String title, String message,
                      Long donationId, String linkPath) {
        if (userId == null || userId.equals(exceptUserId)) {
            return;
        }
        Notification notification = new Notification(users.getReferenceById(userId), type, clip(title, MAX_TITLE),
                clip(message, MAX_MESSAGE));
        if (donationId != null) {
            notification.setDonation(donations.getReferenceById(donationId));
        }
        notification.setLinkPath(linkPath);
        notifications.save(notification);
        log.debug("Notification {} created for user id={}", type, userId);
    }

    private int once(String key, Long userId, String title, String message, Long donationId, String linkPath) {
        return notifications.insertOnce(userId, donationId, NotificationType.DEADLINE_REMINDER.name(),
                clip(title, MAX_TITLE), clip(message, MAX_MESSAGE), linkPath, key, clock.instant());
    }

    private static String donorLink(Subject s) {
        return "/donor/donations/" + s.donationId();
    }

    private static String recipientLink(Subject s) {
        return s.reservationId() == null ? "/recipient/reservations" : "/recipient/reservations/" + s.reservationId();
    }

    private static String volunteerLink(Subject s) {
        return s.assignmentId() == null ? "/volunteer/tasks" : "/volunteer/assignments/" + s.assignmentId();
    }

    private static String q(String text) {
        return "\"" + text + "\"";
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
