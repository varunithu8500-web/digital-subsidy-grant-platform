-- =============================================================================
-- MIGRATION 13 — Password reset tokens & JWT token_version revocation
--
-- Supports Phase 3B-3A Forgot Password & Immediate JWT Revocation:
--   1. Add beneficiary.token_version INT NOT NULL DEFAULT 0 so password resets
--      immediately revoke all previously issued beneficiary JWTs.
--   2. Create password_reset_tokens table to store BCrypt-hashed single-use
--      reset OTPs independently from registration and login OTP columns.
--
-- NOTE: Review statically before executing in your MySQL 8 database.
--       Do NOT modify migrations 10, 11, or 12.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_13;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_13()
BEGIN
    -- 1. beneficiary.token_version for immediate JWT revocation --------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'token_version'
    ) THEN
        ALTER TABLE beneficiary
            ADD COLUMN token_version INT NOT NULL DEFAULT 0
            COMMENT 'Incremented on password reset to revoke previously issued JWTs.';
    END IF;

    -- 2. password_reset_tokens table -----------------------------------------
    -- beneficiary.id is INT AUTO_INCREMENT PRIMARY KEY in 01-schema.sql.
    CREATE TABLE IF NOT EXISTS password_reset_tokens (
        id              BIGINT       AUTO_INCREMENT PRIMARY KEY,
        beneficiary_id  INT          NOT NULL,
        otp_hash        VARCHAR(255) NOT NULL,
        expires_at      DATETIME     NOT NULL,
        failed_attempts INT          NOT NULL DEFAULT 0,
        used            TINYINT(1)   NOT NULL DEFAULT 0,
        created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,

        CONSTRAINT fk_password_reset_beneficiary
            FOREIGN KEY (beneficiary_id)
            REFERENCES beneficiary(id)
            ON DELETE CASCADE,

        INDEX idx_password_reset_beneficiary_used (beneficiary_id, used)
    );
END$$
DELIMITER ;

CALL dsgp_migration_13();
DROP PROCEDURE IF EXISTS dsgp_migration_13;
