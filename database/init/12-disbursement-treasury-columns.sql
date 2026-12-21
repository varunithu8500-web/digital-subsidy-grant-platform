-- =============================================================================
-- MIGRATION 12 — Mock Treasury metadata columns on disbursement_stages
--
-- Supports Phase 3B-2 Mock Treasury Integration:
--   1. Add nullable treasury_reference_no, treasury_mode, treasury_status,
--      and treasury_remarks columns to disbursement_stages.
--   2. Add UNIQUE constraint uk_disbursement_stages_treasury_ref on
--      treasury_reference_no (multiple NULLs are permitted in MySQL 8).
--
-- NOTE: Review statically before executing in your MySQL 8 database.
--       Do NOT modify migrations 10 or 11. Forgot Password uses 13.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_12;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_12()
BEGIN
    -- treasury_reference_no --------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'disbursement_stages'
          AND COLUMN_NAME  = 'treasury_reference_no'
    ) THEN
        ALTER TABLE disbursement_stages
            ADD COLUMN treasury_reference_no VARCHAR(64) NULL
            COMMENT 'Unique Treasury transaction reference (e.g. MOCK-TRY-XXXXXXXX).';
    END IF;

    -- treasury_mode ----------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'disbursement_stages'
          AND COLUMN_NAME  = 'treasury_mode'
    ) THEN
        ALTER TABLE disbursement_stages
            ADD COLUMN treasury_mode VARCHAR(20) NULL
            COMMENT 'Treasury integration mode (MOCK for simulated transactions).';
    END IF;

    -- treasury_status --------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'disbursement_stages'
          AND COLUMN_NAME  = 'treasury_status'
    ) THEN
        ALTER TABLE disbursement_stages
            ADD COLUMN treasury_status VARCHAR(30) NULL
            COMMENT 'Treasury transaction status (MOCK_CONFIRMED | FAILED).';
    END IF;

    -- treasury_remarks -------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'disbursement_stages'
          AND COLUMN_NAME  = 'treasury_remarks'
    ) THEN
        ALTER TABLE disbursement_stages
            ADD COLUMN treasury_remarks VARCHAR(255) NULL
            COMMENT 'Treasury status remark (e.g. SIMULATED — NO REAL FUNDS TRANSFERRED).';
    END IF;

    -- UNIQUE constraint on treasury_reference_no -----------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'disbursement_stages'
          AND INDEX_NAME   = 'uk_disbursement_stages_treasury_ref'
    ) THEN
        ALTER TABLE disbursement_stages
            ADD CONSTRAINT uk_disbursement_stages_treasury_ref
            UNIQUE (treasury_reference_no);
    END IF;
END$$
DELIMITER ;

CALL dsgp_migration_12();
DROP PROCEDURE IF EXISTS dsgp_migration_12;
