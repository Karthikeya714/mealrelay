package com.mealrelay.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Proves the Flyway migrations produced the documented tables and indexes. */
class SchemaMigrationTests extends PersistenceTestBase {

    @Test
    void allMigrationsAppliedSuccessfully() {
        List<String> versions = jdbc.queryForList(
                "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank", String.class);
        assertThat(versions).containsSequence("1", "2", "3", "4", "5", "6");
    }

    @Test
    void allDomainTablesExist() {
        List<String> tables = jdbc.queryForList(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema()",
                String.class);
        assertThat(tables).contains("users", "organizations", "food_donations", "donation_reservations",
                "pickup_assignments", "delivery_confirmations", "handover_tokens", "notifications", "audit_logs");
    }

    @Test
    void documentedIndexesExist() {
        List<String> indexes = jdbc.queryForList(
                "SELECT indexname FROM pg_indexes WHERE schemaname = current_schema()", String.class);
        assertThat(indexes).contains(
                "uq_users_email", "idx_users_organization", "idx_organizations_type_status",
                "idx_food_donations_status_deadline", "idx_food_donations_donor_status",
                "uq_donation_reservations_one_active", "idx_donation_reservations_recipient_status",
                "uq_pickup_assignments_one_open", "idx_pickup_assignments_volunteer_status",
                "uq_delivery_confirmations_assignment", "uq_handover_tokens_one_live", "uq_handover_tokens_hash",
                "idx_notifications_recipient_read",
                "idx_audit_logs_entity", "idx_audit_logs_occurred_at");
    }

    @Test
    void timestampColumnsAreTimestampWithTimeZone() {
        List<String> nonTz = jdbc.queryForList("""
                SELECT table_name || '.' || column_name FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND (column_name LIKE '%\\_at' ESCAPE '\\' OR column_name = 'pickup_deadline')
                  AND table_name <> 'flyway_schema_history'
                  AND data_type <> 'timestamp with time zone'
                """, String.class);
        assertThat(nonTz).isEmpty();
    }
}
