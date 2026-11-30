package com.mealrelay.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * One-time links sent by e-mail (address verification and password reset). Only the SHA-256 hash of a token is stored.
 * A token is spent by one conditional update that checks "not used yet and not expired" in the same statement, so two
 * simultaneous requests cannot both succeed.
 */
@Repository
public class EmailTokenStore {

    public static final String VERIFY_EMAIL = "VERIFY_EMAIL";
    public static final String RESET_PASSWORD = "RESET_PASSWORD";

    private final NamedParameterJdbcTemplate jdbc;

    public EmailTokenStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void create(Long userId, String purpose, String tokenHash, Instant expiresAt, Instant now) {
        jdbc.update("insert into email_tokens (user_id, purpose, token_hash, expires_at, created_at) values (:user, :purpose, :hash, :expires, :now)",
                new MapSqlParameterSource().addValue("user", userId).addValue("purpose", purpose).addValue("hash", tokenHash)
                        .addValue("expires", Timestamp.from(expiresAt)).addValue("now", Timestamp.from(now)));
    }

    /** Spends every unused token of this kind for the person (a new one replaces older ones). */
    public int invalidateOpen(Long userId, String purpose, Instant now) {
        return jdbc.update("update email_tokens set used_at = :now where user_id = :user and purpose = :purpose and used_at is null",
                new MapSqlParameterSource().addValue("user", userId).addValue("purpose", purpose).addValue("now", Timestamp.from(now)));
    }

    /** The person a still-usable token belongs to, without spending it. */
    public Optional<Long> peek(String tokenHash, String purpose, Instant now) {
        return jdbc.query("select user_id from email_tokens where token_hash = :hash and purpose = :purpose and used_at is null and expires_at > :now",
                new MapSqlParameterSource().addValue("hash", tokenHash).addValue("purpose", purpose).addValue("now", Timestamp.from(now)),
                (rs, i) -> rs.getLong("user_id")).stream().findFirst();
    }

    /** Spends the token; returns the person it belonged to, or empty if it is unknown, used or expired. */
    public Optional<Long> consume(String tokenHash, String purpose, Instant now) {
        return jdbc.query("""
                update email_tokens set used_at = :now
                 where token_hash = :hash and purpose = :purpose and used_at is null and expires_at > :now
             returning user_id""",
                new MapSqlParameterSource().addValue("hash", tokenHash).addValue("purpose", purpose).addValue("now", Timestamp.from(now)),
                (rs, i) -> rs.getLong("user_id")).stream().findFirst();
    }

    /** When the latest token of this kind was made for the person, to space out e-mails. */
    public Optional<Instant> latestCreatedAt(Long userId, String purpose) {
        return jdbc.query("select max(created_at) as latest from email_tokens where user_id = :user and purpose = :purpose",
                new MapSqlParameterSource().addValue("user", userId).addValue("purpose", purpose),
                (rs, i) -> rs.getTimestamp("latest")).stream().filter(t -> t != null).map(Timestamp::toInstant).findFirst();
    }
}
