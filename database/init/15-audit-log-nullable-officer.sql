-- =============================================================================
-- MIGRATION 15 — Allow NULL officer_id on audit_logs for beneficiary actions
--
-- Supports recording beneficiary-initiated audit events (e.g.
-- STAGE_DOCUMENT_UPLOADED with role = 'BENEFICIARY') without inventing fake
-- officer IDs. Preserves the existing fk_audit_logs_officer foreign-key
-- constraint for all non-NULL officer_id rows and preserves all existing rows.
--
-- Idempotent and safe to run on fresh or existing MySQL 8.0+ databases.
-- Does NOT modify 01-schema.sql or Migrations 10-14.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_15;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_15()
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'audit_logs'
          AND COLUMN_NAME  = 'officer_id'
          AND IS_NULLABLE  = 'NO'
    ) THEN
        ALTER TABLE audit_logs
            MODIFY COLUMN officer_id BIGINT NULL;
    END IF;
END$$
DELIMITER ;

CALL dsgp_migration_15();
DROP PROCEDURE IF EXISTS dsgp_migration_15;
