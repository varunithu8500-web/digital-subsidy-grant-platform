-- =============================================================================
-- MIGRATION 11 — Non-guessable public tracking reference on scheme_applications
--
-- Supports Stage 1D-4D-2 Public Tracking API:
--   1. Add nullable tracking_reference VARCHAR(64) to scheme_applications.
--   2. Backfill existing rows with unique CSPRNG-generated references using
--      MySQL 8 RANDOM_BYTES() and the unambiguous 31-character alphabet
--      (excluding 0, 1, I, L, O) formatted as:
--      DSGP-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX  (~138.7 bits of entropy).
--   3. Enforce NOT NULL and UNIQUE constraints after backfilling completes.
--
-- NOTE: Review statically before executing in your MySQL 8 database.
-- =============================================================================

DROP PROCEDURE IF EXISTS dsgp_migration_11;

DELIMITER $$
CREATE PROCEDURE dsgp_migration_11()
BEGIN
    DECLARE v_done INT DEFAULT 0;
    DECLARE v_app_id BIGINT;
    DECLARE v_ref VARCHAR(64);
    DECLARE v_alphabet VARCHAR(31) DEFAULT 'ABCDEFGHJKMNPQRSTUVWXYZ23456789';
    DECLARE v_grp INT;
    DECLARE v_chr INT;
    DECLARE v_rand_idx INT;
    DECLARE v_attempts INT;

    DECLARE app_cursor CURSOR FOR
        SELECT id
        FROM scheme_applications
        WHERE tracking_reference IS NULL OR TRIM(tracking_reference) = '';

    DECLARE CONTINUE HANDLER FOR NOT FOUND SET v_done = 1;

    -- 1. Add tracking_reference as nullable first for safe backfill --------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'scheme_applications'
          AND COLUMN_NAME  = 'tracking_reference'
    ) THEN
        ALTER TABLE scheme_applications
            ADD COLUMN tracking_reference VARCHAR(64) NULL
            COMMENT 'Opaque CSPRNG public tracking reference (not derived from id).';
    END IF;

    -- 2. Backfill existing rows lacking a tracking reference ----------------
    OPEN app_cursor;

    backfill_loop: LOOP
        FETCH app_cursor INTO v_app_id;
        IF v_done = 1 THEN
            LEAVE backfill_loop;
        END IF;

        SET v_attempts = 0;

        gen_loop: LOOP
            SET v_attempts = v_attempts + 1;
            IF v_attempts > 10 THEN
                SIGNAL SQLSTATE '45000'
                    SET MESSAGE_TEXT = 'Failed to generate unique tracking_reference after 10 attempts.';
            END IF;

            SET v_ref = 'DSGP';
            SET v_grp = 0;
            WHILE v_grp < 7 DO
                SET v_ref = CONCAT(v_ref, '-');
                SET v_chr = 0;
                WHILE v_chr < 4 DO
                    SET v_rand_idx = (CONV(HEX(RANDOM_BYTES(2)), 16, 10) % 31) + 1;
                    SET v_ref = CONCAT(v_ref, SUBSTRING(v_alphabet, v_rand_idx, 1));
                    SET v_chr = v_chr + 1;
                END WHILE;
                SET v_grp = v_grp + 1;
            END WHILE;

            IF NOT EXISTS (
                SELECT 1
                FROM scheme_applications
                WHERE tracking_reference = v_ref
            ) THEN
                LEAVE gen_loop;
            END IF;
        END LOOP gen_loop;

        UPDATE scheme_applications
        SET tracking_reference = v_ref
        WHERE id = v_app_id;
    END LOOP backfill_loop;

    CLOSE app_cursor;

    -- 3. Enforce NOT NULL once all rows are populated -----------------------
    ALTER TABLE scheme_applications
        MODIFY COLUMN tracking_reference VARCHAR(64) NOT NULL
        COMMENT 'Opaque CSPRNG public tracking reference (not derived from id).';

    -- 4. Enforce UNIQUE constraint if not already present -------------------
    IF NOT EXISTS (
        SELECT 1 FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE()
          AND TABLE_NAME   = 'scheme_applications'
          AND INDEX_NAME   = 'uk_scheme_applications_tracking_reference'
    ) THEN
        ALTER TABLE scheme_applications
            ADD CONSTRAINT uk_scheme_applications_tracking_reference
            UNIQUE (tracking_reference);
    END IF;
END$$
DELIMITER ;

CALL dsgp_migration_11();
DROP PROCEDURE IF EXISTS dsgp_migration_11;
