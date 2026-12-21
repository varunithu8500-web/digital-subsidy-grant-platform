-- =============================================================================
-- MIGRATION 10 — Hardened OTP storage & attempt counters
--
-- Supports Stage 1D-1 OTP security improvements:
--   1. Widen beneficiary.otp_code, beneficiary.login_otp_code, and
--      officers.otp_code from VARCHAR(6) to VARCHAR(255) for BCrypt hashes.
--   2. Add otp_failed_attempts / login_otp_failed_attempts columns with safe
--      default 0 so existing beneficiary and officer rows remain valid.
--   3. Safely clear only stale unhashed (non-BCrypt) pending OTP codes so
--      verification enforces hashed comparison without touching email_verified,
--      passwords, last_otp_verified_at, or any unrelated user data.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_10;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_10()
BEGIN
    -- beneficiary.otp_code -> VARCHAR(255) ----------------------------------
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'otp_code'
    ) THEN
        ALTER TABLE beneficiary
            MODIFY COLUMN otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed registration verification OTP; NULL when none.';
    ELSE
        ALTER TABLE beneficiary
            ADD COLUMN otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed registration verification OTP; NULL when none.';
    END IF;

    -- beneficiary.otp_failed_attempts ----------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'otp_failed_attempts'
    ) THEN
        ALTER TABLE beneficiary
            ADD COLUMN otp_failed_attempts INT NOT NULL DEFAULT 0
            COMMENT 'Consecutive failed registration OTP verification attempts.';
    END IF;

    -- beneficiary.login_otp_code -> VARCHAR(255) ----------------------------
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'login_otp_code'
    ) THEN
        ALTER TABLE beneficiary
            MODIFY COLUMN login_otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed login 2FA OTP; NULL when none.';
    ELSE
        ALTER TABLE beneficiary
            ADD COLUMN login_otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed login 2FA OTP; NULL when none.';
    END IF;

    -- beneficiary.login_otp_expires_at --------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'login_otp_expires_at'
    ) THEN
        ALTER TABLE beneficiary
            ADD COLUMN login_otp_expires_at DATETIME NULL
            COMMENT 'Expiry timestamp for pending login OTP.';
    END IF;

    -- beneficiary.login_otp_failed_attempts ---------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'login_otp_failed_attempts'
    ) THEN
        ALTER TABLE beneficiary
            ADD COLUMN login_otp_failed_attempts INT NOT NULL DEFAULT 0
            COMMENT 'Consecutive failed login OTP verification attempts.';
    END IF;

    -- beneficiary.last_otp_verified_at --------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'beneficiary'
          AND COLUMN_NAME  = 'last_otp_verified_at'
    ) THEN
        ALTER TABLE beneficiary
            ADD COLUMN last_otp_verified_at DATETIME NULL
            COMMENT 'Timestamp of last verified login OTP for 24-hour trust window.';
    END IF;

    -- officers.otp_code -> VARCHAR(255) -------------------------------------
    IF EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'officers'
          AND COLUMN_NAME  = 'otp_code'
    ) THEN
        ALTER TABLE officers
            MODIFY COLUMN otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed officer login OTP; NULL when none.';
    ELSE
        ALTER TABLE officers
            ADD COLUMN otp_code VARCHAR(255) NULL
            COMMENT 'BCrypt-hashed officer login OTP; NULL when none.';
    END IF;

    -- officers.otp_failed_attempts ------------------------------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'officers'
          AND COLUMN_NAME  = 'otp_failed_attempts'
    ) THEN
        ALTER TABLE officers
            ADD COLUMN otp_failed_attempts INT NOT NULL DEFAULT 0
            COMMENT 'Consecutive failed officer OTP verification attempts.';
    END IF;

    -- Safely clear any stale plaintext pending OTP values --------------------
    UPDATE beneficiary
    SET otp_code = NULL,
        otp_expires_at = NULL,
        otp_failed_attempts = 0
    WHERE id > 0
      AND otp_code IS NOT NULL
      AND otp_code NOT LIKE '$2%';

    UPDATE beneficiary
    SET login_otp_code = NULL,
        login_otp_expires_at = NULL,
        login_otp_failed_attempts = 0
    WHERE id > 0
      AND login_otp_code IS NOT NULL
      AND login_otp_code NOT LIKE '$2%';

    UPDATE officers
    SET otp_code = NULL,
        otp_expires_at = NULL,
        otp_failed_attempts = 0
    WHERE id > 0
      AND otp_code IS NOT NULL
      AND otp_code NOT LIKE '$2%';
END$$
DELIMITER ;

CALL dsgp_migration_10();
DROP PROCEDURE IF EXISTS dsgp_migration_10;
