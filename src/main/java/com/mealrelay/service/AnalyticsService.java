package com.mealrelay.service;

import com.mealrelay.config.AppProperties;
import com.mealrelay.dto.Analytics.Activity;
import com.mealrelay.dto.Analytics.AdminDashboard;
import com.mealrelay.dto.Analytics.DeliveryRow;
import com.mealrelay.dto.Analytics.DeliveryTotals;
import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.dto.Analytics.StatusRow;
import com.mealrelay.dto.Analytics.UnitQuantity;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.OrganizationType;
import com.mealrelay.entity.QuantityUnit;
import com.mealrelay.entity.Role;
import com.mealrelay.entity.User;
import com.mealrelay.entity.VerificationStatus;
import com.mealrelay.exception.InvalidFilterException;
import com.mealrelay.repository.AnalyticsQueries;
import com.mealrelay.repository.AnalyticsQueries.DeliveredRow;
import com.mealrelay.repository.AnalyticsQueries.StatusUnitRow;
import com.mealrelay.repository.UserRepository;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Impact reports for administrators and for each person's own history. See docs/analytics.md.
 *
 * <p><b>Four different quantities are never mixed up.</b>
 * <ul>
 *   <li><b>Listed</b>: what donors typed when they published (every donation that was published, whatever
 *       happened to it later). It is the donor's own figure.</li>
 *   <li><b>Reserved</b>: the listed quantity of donations that are reserved right now.</li>
 *   <li><b>Collected</b>: the listed quantity of donations that were picked up and are on the road right now.</li>
 *   <li><b>Delivered (confirmed)</b>: the quantity the receiving organization confirmed it received, taken from the
 *       delivery confirmations. This is the only confirmed figure; it can be lower than what was listed.</li>
 * </ul>
 * Reserved and collected are states <i>now</i>, so a donation is in exactly one of them at a time and nothing is
 * counted twice. Quantities are kept per unit and never added across units, and no figure is converted into
 * "meals": no conversion method is documented, so none is invented.
 */
@Service
public class AnalyticsService {

    /** Statuses that mean the donation was published at some point and not withdrawn. */
    private static final EnumSet<DonationStatus> LISTED = EnumSet.of(DonationStatus.AVAILABLE, DonationStatus.RESERVED,
            DonationStatus.PICKED_UP, DonationStatus.COMPLETED, DonationStatus.EXPIRED, DonationStatus.REJECTED);
    private static final int MAX_TEXT = 100;
    private static final int MAX_PAGE_SIZE = 100;

    private final AnalyticsQueries queries;
    private final UserRepository users;
    private final ZoneId zone;

    public AnalyticsService(AnalyticsQueries queries, UserRepository users, AppProperties properties) {
        this.queries = queries;
        this.users = users;
        this.zone = properties.timeZone();
    }

    // ---------- the administrator's view ----------

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public AdminDashboard adminDashboard(Long adminId, Filter requested) {
        requireAdmin(adminId);
        Filter f = validated(requested);
        List<StatusUnitRow> rows = queries.statusRows(f, zone);
        long failed[] = queries.failedPickups(f, zone);
        return new AdminDashboard(f, rows.stream().mapToLong(StatusUnitRow::donations).sum(), byStatus(rows),
                quantities(rows, LISTED), quantities(rows, EnumSet.of(DonationStatus.RESERVED)),
                quantities(rows, EnumSet.of(DonationStatus.PICKED_UP)), delivered(f),
                failed[0], failed[1],
                queries.countOrganizations(OrganizationType.RECIPIENT.name(), VerificationStatus.PENDING.name()),
                queries.countOrganizations(OrganizationType.RECIPIENT.name(), VerificationStatus.SUSPENDED.name()),
                queries.countSuspendedAccounts(), queries.countOpenComplaints(),
                queries.deliveredPerDay(f, zone));
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Page<DeliveryRow> deliveryReport(Long adminId, Filter requested, int page, int size) {
        requireAdmin(adminId);
        return queries.deliveryPage(validated(requested), zone, pageRequest(page, size));
    }

    // ---------- a person's own history ----------

    /**
     * The same figures, limited to what the signed-in donor, recipient organization or volunteer took part in.
     * The person comes from the session, never from the request, so nobody can read someone else's history.
     */
    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional(readOnly = true)
    public Activity myActivity(Long userId, Filter requested) {
        User user = requireParticipant(userId);
        Filter f = self(validated(requested), user);
        List<StatusUnitRow> rows = user.getRole() == Role.VOLUNTEER ? List.of() : queries.statusRows(f, zone);
        long[] failed = queries.failedPickups(f, zone);
        return new Activity(f, rows.stream().mapToLong(StatusUnitRow::donations).sum(), byStatus(rows),
                quantities(rows, LISTED), quantities(rows, EnumSet.of(DonationStatus.RESERVED)),
                quantities(rows, EnumSet.of(DonationStatus.PICKED_UP)), delivered(f), failed[0],
                user.getRole() == Role.VOLUNTEER ? queries.assignmentCounts(userId, f, zone) : List.of());
    }

    @PreAuthorize("hasAnyRole('DONOR','RECIPIENT','VOLUNTEER')")
    @Transactional(readOnly = true)
    public Page<DeliveryRow> myDeliveries(Long userId, Filter requested, int page, int size) {
        User user = requireParticipant(userId);
        return queries.deliveryPage(self(validated(requested), user), zone, pageRequest(page, size));
    }

    // ---------- helpers ----------

    /** Restricts the filter to the person's own activity and drops any participant the request tried to set. */
    private Filter self(Filter f, User user) {
        Filter clean = new Filter(f.from(), f.to(), f.status(), f.city(), null, null, null, null, null, null, f.chartUnit());
        return switch (user.getRole()) {
            case DONOR -> clean.forDonor(user.getId());
            case RECIPIENT -> clean.forRecipientOrganization(user.getOrganization().getId());
            case VOLUNTEER -> clean.forVolunteer(user.getId());
            case ADMIN -> throw new AccessDeniedException("Administrators use the administration reports");
        };
    }

    private DeliveryTotals delivered(Filter f) {
        List<DeliveredRow> rows = queries.delivered(f, zone);
        return new DeliveryTotals(rows.stream().mapToLong(DeliveredRow::deliveries).sum(),
                rows.stream().map(r -> new UnitQuantity(r.unit(), r.received())).toList(),
                rows.stream().map(r -> new UnitQuantity(r.unit(), r.listed())).toList());
    }

    private static List<StatusRow> byStatus(List<StatusUnitRow> rows) {
        Map<DonationStatus, List<StatusUnitRow>> grouped = new EnumMap<>(DonationStatus.class);
        rows.forEach(r -> grouped.computeIfAbsent(r.status(), s -> new java.util.ArrayList<>()).add(r));
        return grouped.entrySet().stream()
                .map(e -> new StatusRow(e.getKey(), e.getValue().stream().mapToLong(StatusUnitRow::donations).sum(),
                        e.getValue().stream().map(r -> new UnitQuantity(r.unit(), r.quantity())).toList()))
                .toList();
    }

    /** Sums the rows of the given statuses, per unit. Units are never added together. */
    private static List<UnitQuantity> quantities(List<StatusUnitRow> rows, EnumSet<DonationStatus> statuses) {
        Map<QuantityUnit, BigDecimal> perUnit = new LinkedHashMap<>();
        rows.stream().filter(r -> statuses.contains(r.status()))
                .forEach(r -> perUnit.merge(r.unit(), r.quantity(), BigDecimal::add));
        return perUnit.entrySet().stream().map(e -> new UnitQuantity(e.getKey(), e.getValue())).toList();
    }

    private Filter validated(Filter f) {
        Filter filter = f == null ? Filter.none() : f;
        if (filter.from() != null && filter.to() != null && filter.from().isAfter(filter.to())) {
            throw new InvalidFilterException("The start date must not be after the end date.");
        }
        for (String text : new String[]{filter.city(), filter.donorText(), filter.recipientText(), filter.volunteerText()}) {
            if (text != null && text.length() > MAX_TEXT) {
                throw new InvalidFilterException("Search texts can have at most " + MAX_TEXT + " characters.");
            }
        }
        return filter.chartUnit() == null ? filter.withChartUnit(QuantityUnit.KILOGRAM) : filter;
    }

    private static PageRequest pageRequest(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
    }

    private void requireAdmin(Long adminId) {
        users.findById(adminId).filter(u -> u.getRole() == Role.ADMIN && u.isEnabled())
                .orElseThrow(() -> new AccessDeniedException("Only an active administrator may see these reports"));
    }

    private User requireParticipant(Long userId) {
        User user = users.findById(userId).filter(User::isEnabled)
                .orElseThrow(() -> new AccessDeniedException("Unknown or disabled user"));
        if (user.getRole() == Role.RECIPIENT && user.getOrganization() == null) {
            throw new AccessDeniedException("A recipient needs an organization");
        }
        return user;
    }
}
