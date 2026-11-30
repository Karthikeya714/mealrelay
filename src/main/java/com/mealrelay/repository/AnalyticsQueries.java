package com.mealrelay.repository;

import com.mealrelay.dto.Analytics;
import com.mealrelay.dto.Analytics.DayPoint;
import com.mealrelay.dto.Analytics.DeliveryRow;
import com.mealrelay.dto.Analytics.Filter;
import com.mealrelay.entity.DonationStatus;
import com.mealrelay.entity.QuantityUnit;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The aggregate queries behind the impact reports. They run in the database (sums and counts, never row-by-row in
 * Java) and every filter value is a bound parameter: the SQL text is built only from fixed fragments, so nothing a
 * user types can change the query.
 *
 * <p><b>No double counting.</b> Confirmed deliveries are reduced to one row per <i>donation</i> (the latest confirmed
 * confirmation) before anything is added up, so a donation can never be counted twice even if the data held two
 * confirmations for it. Quantities are summed per unit and never across units.
 */
@Repository
public class AnalyticsQueries {

    private final NamedParameterJdbcTemplate jdbc;

    public AnalyticsQueries(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A donation status and unit with how many donations and how much listed quantity. */
    public record StatusUnitRow(DonationStatus status, QuantityUnit unit, long donations, BigDecimal quantity) {
    }

    /** Confirmed deliveries in one unit. */
    public record DeliveredRow(QuantityUnit unit, long deliveries, BigDecimal listed, BigDecimal received) {
    }

    // ---------- building blocks ----------

    /** A WHERE clause and its parameters, built from fixed fragments only. */
    private static final class Where {
        private final StringBuilder sql = new StringBuilder();
        private final MapSqlParameterSource params = new MapSqlParameterSource();

        Where and(String fragment) {
            sql.append(sql.length() == 0 ? " where " : " and ").append(fragment);
            return this;
        }

        Where param(String name, Object value) {
            params.addValue(name, value);
            return this;
        }

        String text() {
            return sql.toString();
        }
    }

    private static OffsetDateTime start(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC);
    }

    /** The first moment after the last day, so the last day is included whole. */
    private static OffsetDateTime endExclusive(LocalDate day, ZoneId zone) {
        return day.plusDays(1).atStartOfDay(zone).toInstant().atOffset(ZoneOffset.UTC);
    }

    /** A LIKE pattern that matches the text anywhere, with the pattern characters of the text itself made literal. */
    static String contains(String text) {
        return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static void dateRange(Where where, Filter f, String column, ZoneId zone) {
        if (f.from() != null) {
            where.and(column + " >= :from").param("from", start(f.from(), zone));
        }
        if (f.to() != null) {
            where.and(column + " < :to").param("to", endExclusive(f.to(), zone));
        }
    }

    /** Conditions on food_donations alone (alias d); participants are looked up with EXISTS. */
    private static Where donationOnly(Filter f, ZoneId zone) {
        Where where = new Where();
        dateRange(where, f, "d.created_at", zone);
        common(where, f);
        if (f.recipientOrganizationId() != null) {
            where.and("exists (select 1 from donation_reservations r where r.donation_id = d.id"
                    + " and r.recipient_organization_id = :recipientOrg)").param("recipientOrg", f.recipientOrganizationId());
        }
        if (f.recipientText() != null) {
            where.and("exists (select 1 from donation_reservations r join organizations o on o.id = r.recipient_organization_id"
                    + " where r.donation_id = d.id and o.name ilike :recipientText escape '\\')")
                    .param("recipientText", contains(f.recipientText()));
        }
        if (f.volunteerId() != null) {
            where.and("exists (select 1 from donation_reservations r join pickup_assignments a on a.reservation_id = r.id"
                    + " where r.donation_id = d.id and a.volunteer_user_id = :volunteerId)").param("volunteerId", f.volunteerId());
        }
        if (f.volunteerText() != null) {
            where.and("exists (select 1 from donation_reservations r join pickup_assignments a on a.reservation_id = r.id"
                    + " join users v on v.id = a.volunteer_user_id where r.donation_id = d.id"
                    + " and (v.email ilike :volunteerText escape '\\' or v.display_name ilike :volunteerText escape '\\'))")
                    .param("volunteerText", contains(f.volunteerText()));
        }
        return where;
    }

    /** Conditions shared by every query: the donation's donor, city and status. */
    private static void common(Where where, Filter f) {
        if (f.status() != null) {
            where.and("d.status = :status").param("status", f.status().name());
        }
        if (f.city() != null) {
            where.and("lower(d.pickup_city) = lower(:city)").param("city", f.city());
        }
        if (f.donorId() != null) {
            where.and("d.donor_user_id = :donorId").param("donorId", f.donorId());
        }
        if (f.donorText() != null) {
            where.and("exists (select 1 from users du where du.id = d.donor_user_id"
                    + " and (du.email ilike :donorText escape '\\' or du.display_name ilike :donorText escape '\\'))")
                    .param("donorText", contains(f.donorText()));
        }
    }

    /** Conditions on a query that already joins reservation r and assignment a to the donation d. */
    private static void joinedParticipants(Where where, Filter f) {
        if (f.recipientOrganizationId() != null) {
            where.and("r.recipient_organization_id = :recipientOrg").param("recipientOrg", f.recipientOrganizationId());
        }
        if (f.recipientText() != null) {
            where.and("exists (select 1 from organizations o where o.id = r.recipient_organization_id"
                    + " and o.name ilike :recipientText escape '\\')").param("recipientText", contains(f.recipientText()));
        }
        if (f.volunteerId() != null) {
            where.and("a.volunteer_user_id = :volunteerId").param("volunteerId", f.volunteerId());
        }
        if (f.volunteerText() != null) {
            where.and("exists (select 1 from users v where v.id = a.volunteer_user_id"
                    + " and (v.email ilike :volunteerText escape '\\' or v.display_name ilike :volunteerText escape '\\'))")
                    .param("volunteerText", contains(f.volunteerText()));
        }
    }

    /**
     * One row per donation: its latest confirmed delivery confirmation. This is the only place deliveries are
     * selected, so every figure built on it counts each donation once.
     */
    private static String latestDeliveries(Where where) {
        return "with latest as (select distinct on (d.id) d.id as donation_id, c.id as confirmation_id, d.unit,"
                + " d.quantity as listed, c.delivered_quantity as received, c.confirmed_at,"
                + " r.recipient_organization_id, a.volunteer_user_id"
                + " from delivery_confirmations c"
                + " join pickup_assignments a on a.id = c.assignment_id"
                + " join donation_reservations r on r.id = a.reservation_id"
                + " join food_donations d on d.id = r.donation_id"
                + where.text()
                + " order by d.id, c.confirmed_at desc, c.id desc) ";
    }

    private Where deliveryWhere(Filter f, ZoneId zone) {
        Where where = new Where();
        where.and("c.status = 'CONFIRMED'");
        dateRange(where, f, "c.confirmed_at", zone);
        common(where, f);
        joinedParticipants(where, f);
        return where;
    }

    // ---------- the queries ----------

    /** Donations by status and unit, with the quantity donors listed. */
    public List<StatusUnitRow> statusRows(Filter f, ZoneId zone) {
        Where where = donationOnly(f, zone);
        return jdbc.query("select d.status, d.unit, count(*) as n, coalesce(sum(d.quantity), 0) as q from food_donations d"
                        + where.text() + " group by d.status, d.unit order by d.status, d.unit", where.params,
                (rs, i) -> new StatusUnitRow(DonationStatus.valueOf(rs.getString("status")),
                        QuantityUnit.valueOf(rs.getString("unit")), rs.getLong("n"), rs.getBigDecimal("q")));
    }

    /** Confirmed deliveries per unit: how many donations, what was listed for them, what was confirmed received. */
    public List<DeliveredRow> delivered(Filter f, ZoneId zone) {
        Where where = deliveryWhere(f, zone);
        return jdbc.query(latestDeliveries(where) + "select unit, count(*) as n, sum(listed) as listed, sum(received) as received"
                        + " from latest group by unit order by unit", where.params,
                (rs, i) -> new DeliveredRow(QuantityUnit.valueOf(rs.getString("unit")), rs.getLong("n"),
                        rs.getBigDecimal("listed"), rs.getBigDecimal("received")));
    }

    /** Confirmed received quantity and deliveries per day, for one unit, oldest day first. */
    public List<DayPoint> deliveredPerDay(Filter f, ZoneId zone) {
        Where where = deliveryWhere(f, zone);
        where.param("zone", zone.getId()).param("unit", f.chartUnit().name());
        return jdbc.query(latestDeliveries(where) + "select (confirmed_at at time zone :zone)::date as day, count(*) as n,"
                        + " sum(received) as received from latest where unit = :unit group by 1 order by 1", where.params,
                (rs, i) -> new DayPoint(rs.getDate("day").toLocalDate(), rs.getLong("n"), rs.getBigDecimal("received")));
    }

    /** One page of confirmed deliveries, newest first, with the names of the parties. */
    public Page<DeliveryRow> deliveryPage(Filter f, ZoneId zone, Pageable pageable) {
        Where where = deliveryWhere(f, zone);
        String cte = latestDeliveries(where);
        Long total = jdbc.queryForObject(cte + "select count(*) from latest", where.params, Long.class);
        MapSqlParameterSource params = new MapSqlParameterSource(where.params.getValues());
        params.addValue("limit", pageable.getPageSize()).addValue("offset", pageable.getOffset());
        List<DeliveryRow> rows = jdbc.query(cte + "select l.confirmation_id, l.confirmed_at, l.donation_id, d.title, l.unit,"
                        + " l.listed, l.received, coalesce(dorg.name, du.display_name) as donor_name, ro.name as recipient_name,"
                        + " vu.display_name as volunteer_name, d.pickup_city"
                        + " from latest l join food_donations d on d.id = l.donation_id"
                        + " join users du on du.id = d.donor_user_id left join organizations dorg on dorg.id = d.donor_organization_id"
                        + " join organizations ro on ro.id = l.recipient_organization_id"
                        + " left join users vu on vu.id = l.volunteer_user_id"
                        + " order by l.confirmed_at desc, l.confirmation_id desc limit :limit offset :offset", params,
                (rs, i) -> {
                    Timestamp confirmed = rs.getTimestamp("confirmed_at");
                    return new DeliveryRow(rs.getLong("confirmation_id"),
                            java.time.LocalDateTime.ofInstant(confirmed.toInstant(), zone), rs.getLong("donation_id"),
                            rs.getString("title"), QuantityUnit.valueOf(rs.getString("unit")), rs.getBigDecimal("listed"),
                            rs.getBigDecimal("received"), rs.getString("donor_name"), rs.getString("recipient_name"),
                            rs.getString("volunteer_name"), rs.getString("pickup_city"));
                });
        return new PageImpl<>(rows, pageable, total == null ? 0 : total);
    }

    /** Failed pickup attempts, and how many different donations they affected, by the day the attempt failed. */
    public long[] failedPickups(Filter f, ZoneId zone) {
        Where where = new Where();
        where.and("a.status = 'FAILED'");
        dateRange(where, f, "a.closed_at", zone);
        common(where, f);
        joinedParticipants(where, f);
        return jdbc.queryForObject("select count(*) as attempts, count(distinct d.id) as donations"
                + " from pickup_assignments a join donation_reservations r on r.id = a.reservation_id"
                + " join food_donations d on d.id = r.donation_id" + where.text(), where.params,
                (rs, i) -> new long[]{rs.getLong("attempts"), rs.getLong("donations")});
    }

    /** A volunteer's pickups by status. */
    public List<Analytics.AssignmentCount> assignmentCounts(Long volunteerId, Filter f, ZoneId zone) {
        Where where = new Where();
        where.and("a.volunteer_user_id = :volunteerId").param("volunteerId", volunteerId);
        dateRange(where, f, "a.assigned_at", zone);
        return jdbc.query("select a.status, count(*) as n from pickup_assignments a" + where.text()
                        + " group by a.status order by a.status", where.params,
                (rs, i) -> new Analytics.AssignmentCount(rs.getString("status"), rs.getLong("n")));
    }

    // ---------- single counts for the dashboard ----------

    public long countOrganizations(String type, String status) {
        Long n = jdbc.queryForObject("select count(*) from organizations where organization_type = :type"
                        + " and verification_status = :status",
                new MapSqlParameterSource("type", type).addValue("status", status), Long.class);
        return n == null ? 0 : n;
    }

    public long countSuspendedAccounts() {
        Long n = jdbc.queryForObject("select count(*) from users where enabled = false", new MapSqlParameterSource(), Long.class);
        return n == null ? 0 : n;
    }

    public long countOpenComplaints() {
        Long n = jdbc.queryForObject("select count(*) from complaints where status in ('OPEN', 'IN_REVIEW')",
                new MapSqlParameterSource(), Long.class);
        return n == null ? 0 : n;
    }

    /** Used by tests and by the service to make an instant from a day, in one place. */
    static Instant startOf(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant();
    }
}
