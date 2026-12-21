-- =============================================================================
-- MIGRATION 11b — Missing base tables required by JPA entities
--
-- Creates six tables that were previously auto-created in local dev via
-- spring.jpa.hibernate.ddl-auto=update and were absent from 01-schema.sql:
--   1. disbursement_plans    (DisbursementPlan)
--   2. disbursement_stages   (DisbursementStage — pre-Migration-12 columns;
--                             Migration 12 adds treasury_* columns & index)
--   3. audit_logs            (AuditLog)
--   4. budget_allocations    (BudgetAllocation)
--   5. eligibility           (Eligibility)
--   6. notifications         (Notification)
--
-- Execution order: strictly between 11-application-tracking-reference.sql
--                  and 12-disbursement-treasury-columns.sql.
-- Safe to run on fresh or existing databases (CREATE TABLE IF NOT EXISTS).
-- =============================================================================

-- 1. disbursement_plans -------------------------------------------------------
-- Parent PK: scheme_applications.id (BIGINT)
CREATE TABLE IF NOT EXISTS disbursement_plans (
    id                BIGINT         AUTO_INCREMENT PRIMARY KEY,
    application_id    BIGINT         NOT NULL,
    total_amount      DECIMAL(12, 2) NOT NULL,
    released_amount   DECIMAL(12, 2) NOT NULL DEFAULT 0.00,
    remaining_amount  DECIMAL(12, 2) NOT NULL,
    disbursement_type VARCHAR(20)    NOT NULL,
    status            VARCHAR(20)    NOT NULL DEFAULT 'PENDING',
    created_at        DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uk_disbursement_plans_application
        UNIQUE (application_id),
    CONSTRAINT fk_disbursement_plans_application
        FOREIGN KEY (application_id)
        REFERENCES scheme_applications(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 2. disbursement_stages ------------------------------------------------------
-- Parent PK: disbursement_plans.id (BIGINT)
-- Note: treasury_reference_no, treasury_mode, treasury_status, treasury_remarks,
--       and uk_disbursement_stages_treasury_ref are added by Migration 12.
CREATE TABLE IF NOT EXISTS disbursement_stages (
    id                     BIGINT         AUTO_INCREMENT PRIMARY KEY,
    disbursement_plan_id   BIGINT         NOT NULL,
    stage_number           INT            NOT NULL,
    amount                 DECIMAL(12, 2) NOT NULL,
    milestone              VARCHAR(500)   NOT NULL,
    due_date               DATE           NULL,
    status                 VARCHAR(20)    NOT NULL DEFAULT 'PENDING',
    compliance_status      VARCHAR(20)    NOT NULL DEFAULT 'PENDING',
    released_at            DATETIME       NULL,
    compliance_remarks     VARCHAR(1000)  NULL,
    compliance_verified_at DATETIME       NULL,
    compliance_verified_by VARCHAR(255)   NULL,

    INDEX idx_disbursement_stages_plan (disbursement_plan_id),
    CONSTRAINT fk_disbursement_stages_plan
        FOREIGN KEY (disbursement_plan_id)
        REFERENCES disbursement_plans(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 3. audit_logs ---------------------------------------------------------------
-- Parent PK: officers.id (BIGINT)
CREATE TABLE IF NOT EXISTS audit_logs (
    id          BIGINT       AUTO_INCREMENT PRIMARY KEY,
    officer_id  BIGINT       NOT NULL,
    role        VARCHAR(50)  NOT NULL,
    action      VARCHAR(100) NOT NULL,
    entity_type VARCHAR(100) NULL,
    entity_id   BIGINT       NULL,
    description VARCHAR(500) NULL,
    timestamp   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,

    INDEX idx_audit_logs_officer (officer_id),
    CONSTRAINT fk_audit_logs_officer
        FOREIGN KEY (officer_id)
        REFERENCES officers(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 4. budget_allocations -------------------------------------------------------
-- Parent PK: schemes.id (BIGINT)
CREATE TABLE IF NOT EXISTS budget_allocations (
    id               BIGINT         AUTO_INCREMENT PRIMARY KEY,
    scheme_id        BIGINT         NOT NULL,
    region           VARCHAR(100)   NOT NULL,
    allocated_amount DECIMAL(15, 2) NOT NULL,
    used_amount      DECIMAL(15, 2) NOT NULL DEFAULT 0.00,
    active           TINYINT(1)     NOT NULL DEFAULT 1,
    created_at       DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       DATETIME       NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT uk_budget_scheme_region
        UNIQUE (scheme_id, region),
    CONSTRAINT fk_budget_allocations_scheme
        FOREIGN KEY (scheme_id)
        REFERENCES schemes(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 5. eligibility --------------------------------------------------------------
-- Matches com.dsgp.eligibility.entity.Eligibility (default Spring naming).
CREATE TABLE IF NOT EXISTS eligibility (
    id                BIGINT     AUTO_INCREMENT PRIMARY KEY,
    beneficiary_id    INT        NULL,
    scheme_id         BIGINT     NULL,
    eligibility_score INT        NULL,
    eligible          TINYINT(1) NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- 6. notifications ------------------------------------------------------------
-- Matches com.dsgp.notification.entity.Notification.
CREATE TABLE IF NOT EXISTS notifications (
    id             BIGINT        AUTO_INCREMENT PRIMARY KEY,
    beneficiary_id INT           NOT NULL,
    application_id BIGINT        NULL,
    stage_number   INT           NULL,
    type           VARCHAR(30)   NOT NULL,
    title          VARCHAR(200)  NOT NULL,
    message        VARCHAR(1000) NOT NULL,
    is_read        TINYINT(1)    NOT NULL DEFAULT 0,
    created_at     DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,

    INDEX idx_notifications_beneficiary_read (beneficiary_id, is_read),
    INDEX idx_notifications_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
