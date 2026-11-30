-- Phase 9: indexes on the foreign key columns that had none. PostgreSQL does not index a foreign key by itself; without
-- one, deleting or updating a referenced user or assignment has to scan the whole referencing table, and the
-- "who decided / who closed" lookups scan too. These are small, rarely written columns, so the cost is negligible.
CREATE INDEX idx_complaints_reviewed_by ON complaints (reviewed_by_user_id) WHERE reviewed_by_user_id IS NOT NULL;
CREATE INDEX idx_delivery_confirmations_confirmed_by ON delivery_confirmations (confirmed_by_user_id) WHERE confirmed_by_user_id IS NOT NULL;
CREATE INDEX idx_donation_reservations_closed_by ON donation_reservations (closed_by_user_id) WHERE closed_by_user_id IS NOT NULL;
CREATE INDEX idx_handover_tokens_created_by ON handover_tokens (created_by_user_id) WHERE created_by_user_id IS NOT NULL;
CREATE INDEX idx_handover_tokens_used_by ON handover_tokens (used_by_user_id) WHERE used_by_user_id IS NOT NULL;
CREATE INDEX idx_organizations_verified_by ON organizations (verified_by_user_id) WHERE verified_by_user_id IS NOT NULL;
CREATE INDEX idx_pickup_assignments_closed_by ON pickup_assignments (closed_by_user_id) WHERE closed_by_user_id IS NOT NULL;
CREATE INDEX idx_users_suspended_by ON users (suspended_by_user_id) WHERE suspended_by_user_id IS NOT NULL;
