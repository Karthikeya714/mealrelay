package com.mealrelay.repository;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The latest known position of a volunteer who is carrying food: one row per assignment, replaced on every update.
 *
 * <p>The write is one SQL statement that checks, in the same statement, that the assignment belongs to this
 * volunteer and is still PICKED_UP, and that the last stored position is old enough, so a request that arrives just
 * as the delivery is confirmed, or a client that sends too often, stores nothing.
 */
@Repository
public class VolunteerLocationStore {

    /** A stored position. */
    public record Stored(BigDecimal latitude, BigDecimal longitude, Integer accuracyMeters, Instant updatedAt) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public VolunteerLocationStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return 1 if the position was stored, 0 if the assignment is not this volunteer's PICKED_UP one or the previous
     * position is more recent than {@code minAgeSeconds}
     */
    public int save(Long assignmentId, Long volunteerId, BigDecimal latitude, BigDecimal longitude, Integer accuracyMeters,
                    Instant now, int minAgeSeconds) {
        return jdbc.update("""
                insert into volunteer_locations (assignment_id, latitude, longitude, accuracy_meters, updated_at)
                select a.id, :lat, :lon, :accuracy, :now
                  from pickup_assignments a
                 where a.id = :assignment and a.volunteer_user_id = :volunteer and a.status = 'PICKED_UP'
                on conflict (assignment_id) do update
                   set latitude = excluded.latitude, longitude = excluded.longitude,
                       accuracy_meters = excluded.accuracy_meters, updated_at = excluded.updated_at
                 where volunteer_locations.updated_at <= :olderThan""",
                new MapSqlParameterSource()
                        .addValue("assignment", assignmentId).addValue("volunteer", volunteerId)
                        .addValue("lat", latitude).addValue("lon", longitude).addValue("accuracy", accuracyMeters)
                        .addValue("now", Timestamp.from(now))
                        .addValue("olderThan", Timestamp.from(now.minusSeconds(minAgeSeconds))));
    }

    public Optional<Stored> find(Long assignmentId) {
        return jdbc.query("select latitude, longitude, accuracy_meters, updated_at from volunteer_locations where assignment_id = :id",
                new MapSqlParameterSource("id", assignmentId),
                (rs, i) -> new Stored(rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"),
                        (Integer) rs.getObject("accuracy_meters"), rs.getTimestamp("updated_at").toInstant()))
                .stream().findFirst();
    }

    public int delete(Long assignmentId) {
        return jdbc.update("delete from volunteer_locations where assignment_id = :id", new MapSqlParameterSource("id", assignmentId));
    }

    /** Removes positions that were not updated since {@code cutoff} (leftovers; normal cleanup happens when a pickup ends). */
    public int deleteOlderThan(Instant cutoff) {
        return jdbc.update("delete from volunteer_locations where updated_at < :cutoff",
                new MapSqlParameterSource("cutoff", Timestamp.from(cutoff)));
    }
}
