package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.AdminViews.AuditRow;
import com.mealrelay.entity.AuditLog;
import com.mealrelay.entity.Role;
import com.mealrelay.exception.InvalidFilterException;
import com.mealrelay.repository.AuditLogRepository;
import com.mealrelay.repository.UserRepository;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only view of the audit log for administrators: who did what and when, newest first, filtered and paged. The
 * log itself is append-only; this service never changes it.
 */
@Service
public class AdminAuditService {

    private static final int MAX_TEXT = 100;

    private final AuditLogRepository auditLogs;
    private final UserRepository users;
    private final ZoneId zone;

    public AdminAuditService(AuditLogRepository auditLogs, UserRepository users, AppProperties properties) {
        this.auditLogs = auditLogs;
        this.users = users;
        this.zone = properties.timeZone();
    }

    /**
     * @param action        part of the action name, for example {@code SUSPENDED}; blank for all
     * @param entityType    exact entity type, for example {@code Organization}; blank for all
     * @param actor         part of the actor's email or name; the word "system" finds work done by the scheduler
     * @param adminsOnly    only actions taken by administrators
     * @param from          first day (in the application's time zone), or null
     * @param to            last day, included whole, or null
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<AuditRow> search(Long adminId, String action, String entityType, String actor, boolean adminsOnly,
                                 LocalDate from, LocalDate to, int page, int size) {
        users.findById(adminId).filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may read the audit log"));
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidFilterException("The start date must not be after the end date.");
        }
        for (String text : new String[]{action, entityType, actor}) {
            if (text != null && text.length() > MAX_TEXT) {
                throw new InvalidFilterException("Search texts can have at most " + MAX_TEXT + " characters.");
            }
        }
        Specification<AuditLog> spec = (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (notBlank(action)) {
                all.add(cb.like(cb.lower(root.get("action")), like(action), '\\'));
            }
            if (notBlank(entityType)) {
                all.add(cb.equal(root.get("entityType"), entityType.trim()));
            }
            if (notBlank(actor)) {
                if ("system".equalsIgnoreCase(actor.trim())) {
                    all.add(cb.isNull(root.get("actor")));
                } else {
                    var joined = root.join("actor", JoinType.LEFT);
                    all.add(cb.or(cb.like(cb.lower(joined.get("email")), like(actor), '\\'),
                            cb.like(cb.lower(joined.get("displayName")), like(actor), '\\')));
                }
            }
            if (adminsOnly) {
                all.add(cb.equal(root.join("actor", JoinType.INNER).get("role"), Role.ADMIN));
            }
            if (from != null) {
                all.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), from.atStartOfDay(zone).toInstant()));
            }
            if (to != null) {
                all.add(cb.lessThan(root.get("occurredAt"), to.plusDays(1).atStartOfDay(zone).toInstant()));
            }
            return cb.and(all.toArray(new Predicate[0]));
        };
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Order.desc("occurredAt"), Sort.Order.desc("id")));
        return auditLogs.findAll(spec, request).map(this::toRow);
    }

    private AuditRow toRow(AuditLog a) {
        Instant at = a.getOccurredAt();
        return new AuditRow(a.getId(), LocalDateTime.ofInstant(at, zone),
                a.getActor() == null ? "system" : a.getActor().getEmail(),
                a.getActor() == null ? null : a.getActor().getRole(), a.getAction(), a.getEntityType(), a.getEntityId(),
                a.getDetails());
    }

    private static boolean notBlank(String text) {
        return text != null && !text.isBlank();
    }

    /** A pattern that matches the text anywhere, with its own % and _ made literal. */
    private static String like(String text) {
        return "%" + text.trim().toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
