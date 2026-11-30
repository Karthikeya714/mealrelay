package com.mealrelay.repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** One-time recovery codes for a lost authenticator. Only hashes are stored; a code is spent by one conditional update. */
@Repository
public class RecoveryCodeStore {

    private final NamedParameterJdbcTemplate jdbc;

    public RecoveryCodeStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Replaces all of the person's codes with these. */
    public void replaceAll(Long userId, List<String> hashes, Instant now) {
        deleteAll(userId);
        for (String hash : hashes) {
            jdbc.update("insert into mfa_recovery_codes (user_id, code_hash, created_at) values (:user, :hash, :now)",
                    new MapSqlParameterSource().addValue("user", userId).addValue("hash", hash).addValue("now", Timestamp.from(now)));
        }
    }

    /** @return true if an unused code with this hash existed and is now spent */
    public boolean consume(Long userId, String hash, Instant now) {
        return jdbc.update("update mfa_recovery_codes set used_at = :now where user_id = :user and code_hash = :hash and used_at is null",
                new MapSqlParameterSource().addValue("user", userId).addValue("hash", hash).addValue("now", Timestamp.from(now))) == 1;
    }

    public int countUnused(Long userId) {
        Integer count = jdbc.queryForObject("select count(*) from mfa_recovery_codes where user_id = :user and used_at is null",
                new MapSqlParameterSource("user", userId), Integer.class);
        return count == null ? 0 : count;
    }

    public void deleteAll(Long userId) {
        jdbc.update("delete from mfa_recovery_codes where user_id = :user", new MapSqlParameterSource("user", userId));
    }
}
