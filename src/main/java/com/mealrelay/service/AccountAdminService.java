package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.AdminViews.AccountRow;
import com.mealrelay.entity.AssignmentStatus;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.PickupAssignment;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.exception.InvalidAccountActionException;
import com.mealrelay.exception.PickupConflictException;
import com.mealrelay.exception.ResourceNotFoundException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.PickupAssignmentRepository;
import com.mealrelay.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrator tools for accounts: list, suspend and reactivate. Every action is audited with the administrator as
 * the actor and needs a reason when suspending.
 *
 * <p>Rules: an administrator cannot suspend an administrator or themselves (so the platform cannot lock itself out),
 * and a volunteer cannot be suspended while carrying food, since that food would be stranded. A suspended
 * volunteer's pickups that have not collected the food yet go back on the board. A suspended account cannot sign in,
 * and anything it tries with an open session is refused, because every service re-reads the account on each call.
 */
@Service
public class AccountAdminService {

    private static final Logger log = LoggerFactory.getLogger(AccountAdminService.class);
    private static final int MAX_REASON = 500;

    private final UserRepository users;
    private final PickupAssignmentRepository assignments;
    private final PickupService pickupService;
    private final AuditLogRepository auditLogs;
    private final Clock clock;
    private final ZoneId zone;

    public AccountAdminService(UserRepository users, PickupAssignmentRepository assignments, PickupService pickupService,
                               AuditLogRepository auditLogs, Clock clock, AppProperties properties) {
        this.users = users;
        this.assignments = assignments;
        this.pickupService = pickupService;
        this.auditLogs = auditLogs;
        this.clock = clock;
        this.zone = properties.timeZone();
    }

    /** What to show: every account, only active ones, or only the suspended (disabled) ones. */
    public enum State {
        ALL, ACTIVE, SUSPENDED
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<AccountRow> list(Role role, State state, String search, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        int filter = state == null ? 0 : state.ordinal();
        String fragment = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        if (fragment.length() > 100) {
            fragment = fragment.substring(0, 100);
        }
        return users.searchAccounts(role, filter, escape(fragment), request).map(this::toRow);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void suspend(Long adminId, Long userId, String reason) {
        User admin = requireAdmin(adminId);
        User target = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (target.getRole() == Role.ADMIN) {
            throw new InvalidAccountActionException("Administrator accounts cannot be suspended here.");
        }
        if (!target.isEnabled()) {
            throw new InvalidAccountActionException("This account is already suspended.");
        }
        String cleanReason = requireReason(reason);

        int released = 0;
        if (target.getRole() == Role.VOLUNTEER) {
            released = releaseVolunteerPickups(adminId, userId);
        }
        // releasing pickups may have cleared the persistence context, so read the account again
        User fresh = users.findById(userId).orElseThrow();
        fresh.suspend(users.getReferenceById(adminId), cleanReason, clock.instant());
        users.saveAndFlush(fresh);
        auditLogs.save(new AuditLog(users.getReferenceById(adminId), "USER_SUSPENDED", "User", userId,
                "role=" + fresh.getRole() + (released > 0 ? ", released " + released + " pickup(s)" : "")));
        log.info("Admin id={} suspended user id={} ({})", admin.getId(), userId, fresh.getRole());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void reactivate(Long adminId, Long userId) {
        User admin = requireAdmin(adminId);
        User target = users.findById(userId).orElseThrow(() -> new ResourceNotFoundException("Account not found"));
        if (target.isEnabled()) {
            throw new InvalidAccountActionException("This account is not suspended.");
        }
        target.reactivate();
        users.saveAndFlush(target);
        auditLogs.save(new AuditLog(admin, "USER_REACTIVATED", "User", userId, "role=" + target.getRole()));
        log.info("Admin id={} reactivated user id={}", admin.getId(), userId);
    }

    // ---------- helpers ----------

    /** Cancels the volunteer's pickups that have not collected the food, and refuses if food is on the road. */
    private int releaseVolunteerPickups(Long adminId, Long volunteerId) {
        long onTheRoad = assignments.countByVolunteerIdAndStatusIn(volunteerId, List.of(AssignmentStatus.PICKED_UP));
        if (onTheRoad > 0) {
            throw new InvalidAccountActionException("This volunteer is carrying food (" + onTheRoad
                    + " pickup(s) on the way). Let the delivery finish, or mark it as failed, before suspending the account.");
        }
        List<Long> waiting = assignments.findByVolunteerIdAndStatus(volunteerId, AssignmentStatus.ASSIGNED).stream()
                .map(PickupAssignment::getId).toList();
        for (Long assignmentId : waiting) {
            try {
                pickupService.cancel(adminId, assignmentId, "The volunteer's account was suspended");
            } catch (PickupConflictException e) {
                throw new InvalidAccountActionException("A pickup could not be released: " + e.getMessage());
            }
        }
        return waiting.size();
    }

    private AccountRow toRow(User u) {
        return new AccountRow(u.getId(), u.getEmail(), u.getDisplayName(), u.getRole(),
                u.getOrganization() == null ? null : u.getOrganization().getName(), u.isEnabled(),
                local(u.getSuspendedAt()), u.getSuspensionReason(),
                u.getSuspendedBy() == null ? null : u.getSuspendedBy().getDisplayName(), local(u.getCreatedAt()));
    }

    private User requireAdmin(Long adminId) {
        return users.findById(adminId).filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may do this"));
    }

    private static String requireReason(String reason) {
        String trimmed = reason == null ? "" : reason.trim();
        if (trimmed.isEmpty()) {
            throw new InvalidAccountActionException("Please give a reason.");
        }
        if (trimmed.length() > MAX_REASON) {
            throw new InvalidAccountActionException("The reason can have at most " + MAX_REASON + " characters.");
        }
        return trimmed;
    }

    /** Makes the characters LIKE treats specially literal, so a search for "50%" finds "50%" and not everything. */
    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private LocalDateTime local(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, zone);
    }
}
