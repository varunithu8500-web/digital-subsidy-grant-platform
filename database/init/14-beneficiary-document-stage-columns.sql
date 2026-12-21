-- =============================================================================
-- MIGRATION 14 — Add application_id and stage_number to beneficiary_documents
--
-- Supports stage- and application-scoped documents mapped in
-- com.dsgp.beneficiary.entity.BeneficiaryDocument:
--   1. application_id BIGINT NULL  (nullable scalar column; no JPA FK)
--   2. stage_number   INT    NULL  (nullable scalar column)
--
-- Idempotent and safe to run on fresh or existing MySQL 8.0 databases.
-- Does NOT modify 01-schema.sql or Migrations 10-13.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_14;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_14()
BEGIN
    -- application_id ---------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary_documents'
          AND COLUMN_NAME  = 'application_id'
    ) THEN
        ALTER TABLE beneficiary_documents
            ADD COLUMN application_id BIGINT NULL
            COMMENT 'Optional scheme_applications.id associated with this document.';
    END IF;

    -- stage_number -----------------------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary_documents'
          AND COLUMN_NAME  = 'stage_number'
    ) THEN
        ALTER TABLE beneficiary_documents
            ADD COLUMN stage_number INT NULL
            COMMENT 'Optional disbursement stage number associated with this document.';
    END IF;
END$$
DELIMITER ;

CALL dsgp_migration_14();
DROP PROCEDURE IF EXISTS dsgp_migration_14;
