# DSGP Test & Verification Report

**Project:** Digital Subsidy and Grant Administration Platform (DSGP)  
**Program:** Infosys Springboard Virtual Internship 7.0  
**Report Date:** 2026-12-25  
**Deployed Backend Commit:** `fde42e9a6747cd002364b812e42967759517a115` (`fde42e9`)  
**Deployed Frontend Commit:** `2043a66c28c80272054641709e26bf22b81d764a` (`2043a66`)

> **Simulation Disclaimer:** All disbursement and Treasury tests used the simulated **Mock Treasury** adapter (`TreasuryClient` → `MockTreasuryClient`). **No real banking, PFMS, DBT, or government Treasury system is connected, and no real funds were transferred.**

---

## 1. Automated Test Summary

Automated tests run locally against isolated H2 in-memory / mocked dependencies and do **not** connect to production MySQL or external APIs.

| Suite | Command | Result | Notes |
|---|---|---|---|
| **Backend (Maven / JUnit 5)** | `mvn -o test` (Java 21 + ByteBuddy agent) | **`459` run, `0` failures, `0` errors, `0` skipped** (`BUILD SUCCESS`) | Covers **`36` test classes**: controllers, services, security/RBAC, ownership/district scoping, Brevo HTTP client, eligibility rules, Mock Treasury, notifications/cooldown, nullable-officer H2 JPA audit logging, public tracking |
| **Frontend Unit Tests** | `node --test frontend/src/utils/roleAccess.test.js frontend/src/utils/villageField.test.js frontend/src/utils/notificationState.test.js` | **`21/21` passed** across **`3` test files** (`0` failed) | Covers village field state/fallback/preservation (9), analytics + District Approve + Pending Stage Docs role visibility (9), and unread badge + pending panel states (3) |
| **Frontend Lint** | `npm --prefix frontend run lint` (`oxlint`) | **PASS** (`0` errors, `25` pre-existing warnings) | No new lint errors introduced |
| **Frontend Production Build** | `npm --prefix frontend run build` (`vite build`) | **PASS** (`✓ built in 770ms`) | Outputs `frontend/dist` cleanly |

> **Independent Final Review:** Local notification, nullable-officer audit, and pending-document hardening changes scored **`9.4 / 10`** in a strictly read-only review.

### Highlighted Regression Test Classes
- `BrevoEmailDeliveryServiceTest` (`5/5`): request headers (`api-key`, `Accept`, `Content-Type`), JSON payload, HTTP `201` success, HTTP `401`/`500` failures (asserts API key never leaked), `SocketTimeoutException` / `ResourceAccessException`, blank API key fail-fast.
- `OwnershipAuthorizationTest` (`13/13`): class-level `@Transactional(readOnly = true)` verification, matching district allowed (`requireApplicationAccess`, `requireOfficerDistrictAccessForApplication`, `requireStageDocumentAccess`), district mismatch denied, unauthorized beneficiary and `FINANCE_APPROVER` non-finance status denied.
- `RoleBasedAccessControlTest`: `PATCH /verification/applications/*/criteria/*` allows `FIELD_OFFICER`, `DISTRICT_OFFICER`, `FINANCE_APPROVER`; denies `BENEFICIARY` and `ADMIN`.
- `VerificationServiceImplTest$UpdateCriterion` (`5/5`): stage-level isolation ensuring `FINANCE_APPROVER` updates only `FINANCE` criteria (rejected on `FIELD`/`DISTRICT`) and `FIELD_OFFICER`/`DISTRICT_OFFICER` are rejected on `FINANCE` criteria.
- `BeneficiaryServiceImplTest` (`22/22`) and `BeneficiaryControllerTest` (`27/27`).
- `WorkflowNotificationListenerTest` (`9/9`): Finance Approval email, Stage Release email preserving `[MOCK Treasury ref: ... — SIMULATED, no real funds transferred]`, duplicate suppression, `MailException` isolation, active-only `FINANCE_APPROVER` non-PII stage-document alerts, concurrent `CountDownLatch` cooldown atomicity, failed-send cooldown release for retries, disabled feature flags, and null-officer `AuditLogResponse` mapping.
- `BeneficiaryServiceImplStageDocTest` (`2/2`): Stage 2 upload records `STAGE_DOCUMENT_UPLOADED` (`role = 'BENEFICIARY'`) and publishes `StageDocumentSubmittedEvent`; initial upload (`stageNumber == null`) publishes neither.
- `AuditLogNullOfficerIntegrationTest` (`@DataJpaTest`, H2): persists and reloads `AuditLog` with `officer = null`.
- `DisbursementControllerTest$PendingStageDocuments` (`2/2`): empty queue returns `[]` with no `schemeApplicationRepository` interaction; populated queue batch-fetches via `findAllById` (no N+1) and omits `beneficiaryId`.

---

## 1b. Isolated Local MySQL `8.0.46` Verification (Docker)

Verified locally in ephemeral `mysql:8.0` (`8.0.46`) containers bound only to `127.0.0.1:3307` with fresh test-only credentials (removed after testing). **Migration `15` has NOT yet been applied to Railway production, and the new optional email notifications (both flags default to `false`) have NOT been enabled or tested in production.**

| Check | Result | Notes |
|---|---|---|
| **Ordered migrations (`01`–`15`, incl. `11b`)** | **PASS** | All `16` SQL scripts initialized cleanly (`19` tables) |
| **Migration `15` (`audit_logs.officer_id`)** | **PASS** | `bigint`, `IS_NULLABLE = YES`; `fk_audit_logs_officer -> officers(id)` preserved; re-run exit `0` (idempotent) |
| **Nullable beneficiary audit insert & FK check** | **PASS** | `NULL` `officer_id` insert succeeded (`role = 'BENEFICIARY'`, `action = 'STAGE_DOCUMENT_UPLOADED'`); invalid `officer_id = 999999` rejected by FK (`1452`) |
| **Pending Stage 2/3 document query** | **PASS** | Returned only unverified Stage `2` (`STAGE_2_INVOICE`) and Stage `3` (`FINAL_COMPLETION_REPORT`) with `PM-KISAN Samman Nidhi`; excluded verified Stage `2` and initial `IDENTITY_PROOF`; returned `0` rows after marking verified |
| **Container cleanup** | **PASS** | Both temporary containers removed (`LEFTOVER_CONTAINERS=[]`) |

---

## 2. Production Deployment Verification (Manual & Live Checks)

| Component | Environment / URL | Verification | Status |
|---|---|---|---|
| **Backend API** | Railway (`graceful-endurance` / `production`) — `https://digital-subsidy-grant-platform-production.up.railway.app` | Deployment `c35f9be8-c3bc-4456-a871-918f0dda32b4` (`fde42e9`): `SUCCESS`; `GET /api/v1/actuator/health` → **HTTP `200` `{"status":"UP"}`**; `prod` profile; Tomcat on `8080` `/api/v1`; `HikariPool-1` MySQL connected; zero startup errors | **PASS** |
| **Container Runtime Security** | Docker (`eclipse-temurin:21-jre-alpine` + `su-exec` + `docker-entrypoint.sh`) | Verified both locally (fresh root-owned volume non-recursive `chown` to `dsgp:dsgp`, read/write/delete, `/proc/1/status` `Name: java`, `Uid: 100`, `Gid: 101`) and live in Railway logs (`PID 1 started by dsgp in /app`) | **PASS** |
| **Persistent Upload Volume** | Railway volume `digital-subsidy-grant-platform-volume` | Mounted at `/app/uploads` (`500 MB`, `READY`), `UPLOAD_DIR=/app/uploads`, `RAILWAY_RUN_UID` unset | **PASS** *(attached & configured; cross-restart file test not separately executed)* |
| **Database** | Railway MySQL 9 (`mysql-volume`, `500 MB`, private network) | All 15 ordered initialization scripts executed cleanly; `19` tables, `3` active schemes, `5` seeded officers + `1` bootstrapped `ADMIN`; `DB_SSL_MODE=REQUIRED` | **PASS** |
| **Email / OTP Delivery** | Brevo HTTPS API (`MAIL_PROVIDER=brevo`) | Live officer login OTPs delivered over HTTPS port `443` and verified (`POST /auth/officer-login -> 200`, `POST /auth/officer-verify-otp -> 200`); `MANAGEMENT_HEALTH_MAIL_ENABLED=false` keeps Actuator health `UP` | **PASS** |
| **Frontend SPA** | Vercel (`dsgp-frontend`) — `https://dsgp-frontend.vercel.app` | Deployment `dpl_Dhx84VEkzapQLV9G62w3HCxqQTHh` (`2043a66`): `READY`; `/register` and `/officer-dashboard` return HTTP `200`; bundle preserves Railway `VITE_API_BASE_URL` with no duplicate `/api/v1` | **PASS** |
| **Public Tracking** | `GET /api/v1/public/tracking/{reference}` | Missing reference returns uniform HTTP `404` unauthenticated (no PII leak) | **PASS** |

---

## 3. Authentication & Authorization Verification

- **Unauthenticated protection (live HTTP probes):** All checked protected endpoints returned **HTTP `401`** without a JWT (`/beneficiaries`, `/applications`, `/eligibility/beneficiary/1`, `/disbursements/plans`, `/notifications/beneficiary/1`, `/audit-logs`, `/beneficiaries/1/documents`, `/admin/officers`, `/admin/budgets`, `/schemes/admin/all`, `/disbursements/analytics`).
- **`ADMIN` bootstrap & cleanup:** Provisioned once via `ADMIN_BOOTSTRAP_PASSWORD` (`ADMIN=1`, `active=1`); `ADMIN_BOOTSTRAP_PASSWORD` was subsequently removed (`UNSET`) with the `ADMIN` account unaffected.
- **Role-based dashboard visibility (live verified):**
  - `FIELD_OFFICER` no longer calls `/api/v1/disbursements/analytics` (previously returned HTTP `403`, resolved in `5191d5f`).
  - `DISTRICT_OFFICER` loads `/api/v1/disbursements/analytics` with **HTTP `200`**.
  - District scoping enforces case-insensitive district matching (`Salem` application hidden from `tiruvallur` officer, visible to `Salem` officer).
  - `FINANCE_APPROVER` operates as a global authority across all districts/states, restricted to finance-stage and approved statuses (`FIELD_APPROVED`, `DISTRICT_APPROVED`, `APPROVED`).
- **Session & secret hygiene:** Zero API keys, passwords, JWTs, OTPs, or personal email addresses appear in application logs or reports.

---

## 4. End-to-End Production Workflow Verification

| Stage | Verified Evidence (Redacted / Non-PII) | Status |
|---|---|---|
| **Beneficiary Registration & OTP** | Completed registration with manual village fallback (`012caff`), email verified (`email_verified = 1`), document uploads stored | **VERIFIED** |
| **Eligibility Scoring & Routing** | Score above `80` routed directly to `DISTRICT_REVIEW` for `app_id = 1` (`scheme_id = 1`, `Salem`) | **VERIFIED** |
| **District Officer Review & Approval** | Document downloads (`1, 3, 4`) → HTTP `200`; criteria `4–8` patched → HTTP `200` (after `e1f9144` fixed `LazyInitializationException`); District Approve enabled for `DISTRICT_REVIEW` (`2043a66`) and executed | **VERIFIED** |
| **Finance Approver Review & Approval** | All 9 Finance criteria (`9–17`) patched → HTTP `200` (after `fde42e9` updated `SecurityConfig`); `POST /verification/applications/1/finance-approve` → **HTTP `200`** (`167 ms`); `application_status = APPROVED`, `sanctioned_amount = 6000.00` | **VERIFIED** |
| **Staged Disbursement Plan Creation** | Auto-created `disbursement_plans.id = 1` (`STAGED`, `total_amount = 6000.00`, 3 stages: `2400.00`, `2100.00`, `1500.00`) | **VERIFIED** |

---

## 5. Stage 1 Mock Treasury Verification (`MOCK-TRY-CNWPJCQ7`)

Read-only MySQL verification after the Finance Approver executed compliance → verify → release on Stage 1:

- **Disbursement Plan `1`:** `total_amount = 6000.00`, `released_amount = 2400.00`, `remaining_amount = 3600.00`, `status = PARTIALLY_RELEASED`
- **Stage `1` (`2400.00`):**
  - `status = RELEASED`
  - `compliance_status = COMPLETED`
  - `released_at = 2026-12-25 15:44:11`
  - `treasury_reference_no = MOCK-TRY-CNWPJCQ7`
  - `treasury_mode = MOCK` *(simulated — no real funds transferred)*
  - `treasury_status = MOCK_CONFIRMED`
- **Stages `2` (`2100.00`) and `3` (`1500.00`):** Unchanged (`PENDING` / `PENDING`, all Treasury columns `NULL`).

---

## 6. Audit Logging Verification

Verified 3 immutable records in production `audit_logs`:

| ID | Action | Entity Type | Entity ID | Timestamp (UTC) |
|---|---|---|---|---|
| `1` | `COMPLIANCE_STATUS_UPDATED` | `DISBURSEMENT_STAGE` | `1` | `2026-12-25 15:39:17` |
| `2` | `DISBURSEMENT_STAGE_VERIFIED` | `DISBURSEMENT_STAGE` | `1` | `2026-12-25 15:43:08` |
| `3` | `DISBURSEMENT_STAGE_RELEASED` | `DISBURSEMENT_STAGE` | `1` | `2026-12-25 15:44:11` |

---

## 7. Known Limitations & Future Improvements

- **Simulated Treasury only:** Replace `MockTreasuryClient` with an authenticated government/bank adapter only for real-world deployment.
- **Brevo sender deliverability:** Free-tier Single Sender Verification allows sending without a custom domain (`300` emails/day), but a custom domain with SPF/DKIM is recommended to avoid DMARC spam filtering.
- **Cross-restart upload persistence proof:** Local Docker tests verified root-owned volume ownership and R/W; a controlled Railway upload → redeploy → download test can be performed separately.
- **Full Indian village dataset:** Only 1 sample village (`Pune`) is seeded; the registration UI falls back to manual text input for all other talukas.
- **Unique index on `officers.email`:** `AdminOfficerServiceImpl` currently enforces uniqueness on `username` only; adding email uniqueness validation + DB constraint is a recommended hardening improvement.
- **Admin config audit coverage:** Extending `audit_logs` to cover `ADMIN` officer/scheme/budget edits and authentication events would provide fuller operational traceability.
- **State-level `FINANCE_APPROVER` scoping:** Not currently implemented (global role by design).
- **Frontend component tests:** Current frontend tests cover pure utility logic via `node:test`; adding React Testing Library / Playwright E2E tests would expand UI regression coverage.
