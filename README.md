# Digital Subsidy & Grant Administration Platform (DSGP)

An **Infosys Springboard internship project** — a full-stack web platform for administering government subsidy and grant schemes across the complete lifecycle: beneficiary registration and email OTP verification, automated eligibility scoring, multi-level verification (**Field Officer → District Officer → Finance Approver**), staged fund disbursement with **simulated Mock Treasury integration**, compliance tracking, regional analytics with PDF/Excel export, automatic in-app notifications, and privacy-safe public application tracking.

> **Academic / Internship Disclaimer:** This platform is a demonstration/academic application developed for the **Infosys Springboard Virtual Internship 7.0**. It is deployed publicly for demonstration on **Railway** (backend + MySQL) and **Vercel** (frontend), and integrates with a **simulated Mock Treasury adapter only** (`MOCK-TRY-XXXXXXXX`) — it does **not** connect to real banks, PFMS, DBT, or government Treasury systems and does **not** transfer real funds.

---

## Technology Stack

| Layer | Technology |
|-------|-----------|
| **Backend** | Java 21, Spring Boot 3.3.2, Spring Security, Spring Data JPA / Hibernate, Spring Boot Actuator |
| **Frontend** | React 19, Vite 8, React Router 7 |
| **Database** | MySQL 8.0 (`digital_subsidy_grant`); H2 2.2.224 in-memory for isolated automated tests |
| **Containerization** | Docker (multi-stage builds), Docker Compose, Nginx 1.27 Alpine (SPA fallback & reverse proxy) |
| **Security** | HS256 JWT (JJWT 0.12.5) with `tokenVersion` revocation, BCrypt hashing, stateless sessions, env-backed CORS |
| **Email / OTP** | Provider-selectable `EmailDeliveryService`: **Brevo HTTPS API** (`MAIL_PROVIDER=brevo` on Railway) or Spring Mail SMTP (`MAIL_PROVIDER=smtp` default for local dev), `dotenv-java` local `.env` loader |
| **Reporting** | Apache POI 5.3.0 (`.xlsx`), OpenPDF 2.0.3 (`.pdf`) |
| **Build / Lint** | Maven (backend), `oxlint` (frontend) |

---

## Key Features & Five User Roles

| Role | Responsibilities |
|------|-----------------|
| **`BENEFICIARY`** | Self-registration with email OTP, password reset, profile management, scheme discovery, eligibility scoring, document upload/download, application submission/resubmission, private & public tracking, in-app notifications |
| **`FIELD_OFFICER`** | District-scoped ground verification, criteria review, document verification, request correction, field approve/reject, escalate to District Officer |
| **`DISTRICT_OFFICER`** | District-scoped review, district approve/reject, audit log & analytics read access |
| **`FINANCE_APPROVER`** | **Global finance authority** (cross-district and cross-state, status-scoped to `FIELD_APPROVED`, `DISTRICT_APPROVED`, `APPROVED`), final approval/rejection, finance-stage criteria verification, disbursement plan & stage verification, simulated Mock Treasury release, audit & analytics access |
| **`ADMIN`** | Officer lifecycle management, budget allocation management, scheme CRUD, full audit log & analytics access *(authenticates via email + password + OTP like all officer roles)* |

### Supported Schemes & Eligibility Scoring

The weighted rule-based eligibility engine (`EligibilityScoringEngine`) evaluates applicant profiles against scheme-specific rules and persists fresh evaluation results. Normalized alias matching supports:

- **PM-KISAN Samman Nidhi** (`PM-KISAN` / `PM-KISAN Samman Nidhi` / `Pradhan Mantri Kisan Samman Nidhi`) — Agriculture / Farmers (`₹6,000` per year)
- **National Scholarship Portal** (`NSP` / `National Scholarship Portal` / `National Scholarship Portal (NSP)`) — Education / Students (up to `₹50,000`)
- **Prime Minister's Employment Generation Programme** (`PMEGP` / `Prime Minister's Employment Generation Programme`) — Business & Entrepreneurship / Entrepreneurs (up to `₹17,50,000`)

Application submission **re-evaluates eligibility** using the beneficiary's current profile (preventing submission with stale `ELIGIBLE` results) and enforces the rejection cooling period.

---

## End-to-End Application Workflow

```text
Beneficiary (Register + Email OTP → Profile → Eligibility Check → Documents → Submit)
    ↓
Field Officer (District-scoped Review: Start → Criteria → Request Correction | Approve | Reject | Escalate)
    ↓
District Officer (District-scoped Review: Approve | Reject)
    ↓
Finance Approver (Final Approve | Reject → Create Disbursement Plan & Stages → Verify Compliance)
    ↓
Mock Treasury Adapter (Simulated Release → MOCK-TRY-XXXXXXXX | MOCK_CONFIRMED or FAILED)
```

### Mock Treasury Integration

- Implemented via the `TreasuryClient` interface and `MockTreasuryClient` adapter (`com.dsgp.integration.treasury`).
- **Simulation only:** generates unique references (`MOCK-TRY-XXXXXXXX`), records `mode = MOCK`, `status = MOCK_CONFIRMED` (or `FAILED` when failure simulation is enabled), and stamps `SIMULATED — NO REAL FUNDS TRANSFERRED`.
- **Latest verified live production test reference:** `MOCK-TRY-CNWPJCQ7` (`DISBURSEMENT_STAGE` `1`, `₹2,400.00` of `₹6,000.00` staged plan `1`, `treasury_mode = MOCK`, `treasury_status = MOCK_CONFIRMED`, **no real money transferred**).
- Uses pessimistic row locking (`findByIdForUpdate`) and a unique DB constraint (`uk_disbursement_stages_treasury_ref`) to prevent duplicate releases.

---

## Authentication, Security & Audit

- **Authentication enforcement:** `app.security.require-authentication` defaults to `true` across code (`SecurityConfig`, `OwnershipAuthorizationService`), `application.properties`, and `application-prod.properties`.
- **JWT & immediate revocation:** Stateless HS256 JWTs (`JJWT 0.12.5`). `JwtService` fails fast at startup if `JWT_SECRET` is missing, placeholder, invalid Base64, or shorter than 256 bits. Successful password resets increment `beneficiary.token_version`, immediately revoking previously issued beneficiary JWTs.
- **OTP security:** BCrypt-hashed OTPs with expiry, 5-attempt lockout, 60-second resend cooldown, and single-use validation for registration, login, officer second-factor login, and forgot-password flows (`password_reset_tokens`).
- **RBAC & ownership protection:** URL-level role checks (`SecurityConfig`), beneficiary ownership/IDOR guards (`OwnershipAuthorizationService`), and live district scoping for `FIELD_OFFICER` and `DISTRICT_OFFICER`.
- **Environment-backed CORS:** `app.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`) supports comma-separated origins (trimmed and deduplicated) with credentials enabled; no wildcard origins.
- **Trusted audit logging:** Sensitive officer actions record immutable entries in `audit_logs` using authenticated principal identity.
- **Email delivery (SMTP + Brevo HTTPS):** Provider-selectable `EmailDeliveryService` switches via `MAIL_PROVIDER` (`smtp` default for local development; `brevo` on Railway because trial environments block outbound SMTP port `587`). Brevo uses Spring Boot `RestClient` over HTTPS (`443`) with explicit connect/read timeouts and never logs API keys, OTPs, reset tokens, or email bodies.
- **All officer roles require email + password + OTP:** `FIELD_OFFICER`, `DISTRICT_OFFICER`, `FINANCE_APPROVER`, and `ADMIN` all authenticate via **`/officer-login`** using their registered **email address** (not username), password, and a 6-digit email OTP (5-minute expiry, 24-hour trust window after verification).
- **Non-root container execution with persistent uploads:** `Dockerfile` installs `su-exec` and uses `docker-entrypoint.sh` to align top-level `/app/uploads` ownership (non-recursive `chown dsgp:dsgp`) on freshly mounted volumes before dropping privileges via `exec su-exec dsgp "$@"` so `java` always runs as **PID 1** under non-root user `dsgp` (UID `100` / GID `101`).
- **Location master data & village fallback:** `03-locations.sql`, `04-locations-complete.sql`, and `05-new-district-talukas.sql` seed states, districts, and talukas; only 1 sample village (`Pune` under `Maharashtra → Pune → Haveli`) is seeded. On `/register`, when a selected taluka has zero seeded villages after loading completes, the Village field automatically switches from a `<select>` dropdown to an optional text input (`"Enter village / town / city name"`).

### Application Tracking & Notifications

- **Public tracking (`GET /api/v1/public/tracking/{reference}`):** Uses CSPRNG `DSGP-...` tracking references and returns only non-PII status fields; unknown/malformed references return a uniform `404`.
- **Private tracking (`GET /api/v1/verification/applications/{id}`):** Requires authentication and ownership/district authorization.
- **Automatic in-app notifications:** Transactional `AFTER_COMMIT` listener (`WorkflowNotificationListener`) creates notifications for application submit/resubmit, correction requests, field/district/finance decisions, and successful disbursement stage releases, with unread count badge on the beneficiary dashboard (`Dashboard.jsx`) and optional flag-gated email alerts (`NOTIFICATION_EMAIL_ENABLED` and `OFFICER_STAGE_DOC_EMAIL_ENABLED`, both default **`false`**).
- **Stage 2/3 document-review queue & beneficiary audit logging:** Beneficiaries uploading Stage 2/3 compliance documents record `STAGE_DOCUMENT_UPLOADED` in `audit_logs` (`role = 'BENEFICIARY'`, `officer_id = NULL`, enabled by Migration `15`) and publish a non-PII `StageDocumentSubmittedEvent` with atomic `ConcurrentHashMap.compute` cooldown and retry-on-failure handling. `FINANCE_APPROVER` accounts can inspect unverified Stage 2/3 submissions via `GET /api/v1/disbursements/stages/pending-documents` and the **Pending Stage Documents** dashboard panel.
- **Compliance reminders:** `DisbursementReminderScheduler` checks approaching due dates (within 3 days) and overdue stages (`NON_COMPLIANT`) without creating duplicate alerts.

---

## Environment Variables

Copy `.env.example` to a git-ignored `.env` file in the project root (never commit real secrets). Replace all placeholder values locally:

```env
# Spring profile (set to prod for Docker / staging deployments)
SPRING_PROFILES_ACTIVE=prod

# Spring Boot datasource (DB_PASSWORD has no fallback in application-prod.properties)
DB_HOST=localhost
DB_PORT=3306
DB_NAME=digital_subsidy_grant
DB_USERNAME=dsgp_user
DB_PASSWORD=YOUR_DB_PASSWORD_HERE

# MySQL container passwords (used by compose.yaml; MYSQL_PASSWORD maps to DB_PASSWORD)
MYSQL_ROOT_PASSWORD=YOUR_MYSQL_ROOT_PASSWORD_HERE
MYSQL_PASSWORD=YOUR_MYSQL_PASSWORD_HERE

# Required JWT signing secret (Base64-encoded key >= 256 bits / 32 bytes)
JWT_SECRET=YOUR_BASE64_ENCODED_256BIT_JWT_SECRET_HERE
JWT_EXPIRATION_MS=86400000
SECURITY_REQUIRE_AUTHENTICATION=true

# Allowed frontend CORS origins (comma-separated; required in prod profile)
CORS_ALLOWED_ORIGINS=http://localhost:5173,http://localhost:5174

# Document upload directory (use /app/uploads persistent volume in Docker)
UPLOAD_DIR=./uploads

# Frontend build-time API base URL (/api/v1 for same-origin proxy, or https://<api-host>/api/v1)
VITE_API_BASE_URL=http://localhost:8080/api/v1

# Email provider selection (smtp | brevo)
# Default is smtp for local dev. On Railway (where SMTP port 587 is blocked), use brevo:
MAIL_PROVIDER=smtp
BREVO_API_KEY=YOUR_BREVO_API_KEY_HERE
BREVO_API_URL=https://api.brevo.com/v3/smtp/email
BREVO_CONNECT_TIMEOUT_MS=5000
BREVO_READ_TIMEOUT_MS=10000
OTP_FROM_ADDRESS=YOUR_VERIFIED_SENDER_EMAIL_HERE

# SMTP (used when MAIL_PROVIDER=smtp; missing credentials do not block startup)
SMTP_HOST=smtp.gmail.com
SMTP_PORT=587
SMTP_USER=YOUR_SMTP_USER_HERE
SMTP_PASSWORD=YOUR_SMTP_APP_PASSWORD_HERE

# Keep false when SMTP is unavailable so /api/v1/actuator/health stays UP
MANAGEMENT_HEALTH_MAIL_ENABLED=false

# Optional workflow notification email flags (both default to false)
NOTIFICATION_EMAIL_ENABLED=false
OFFICER_STAGE_DOC_EMAIL_ENABLED=false
OFFICER_STAGE_DOC_COOLDOWN_MINUTES=10

# Optional: bootstraps initial ADMIN account once on a fresh DB when password is set
# Can be safely removed after initial ADMIN creation
ADMIN_BOOTSTRAP_USERNAME=admin
ADMIN_BOOTSTRAP_EMAIL=YOUR_ADMIN_EMAIL_HERE
ADMIN_BOOTSTRAP_PASSWORD=YOUR_STRONG_ADMIN_PASSWORD_HERE
```

---

## Database Initialization & Migrations (`database/init/`)

Scripts execute in lexicographical order on a **fresh, empty** MySQL 8.0 database:

1. `01-schema.sql` — Core baseline schema (12 tables)
2. `02-seed.sql` — `SET NAMES utf8mb4;` + scheme master data (`PM-KISAN`, `NSP`, `PMEGP`) and demo officer accounts *(change default passwords before any real use)*
3. `03-locations.sql`, `04-locations-complete.sql`, `05-new-district-talukas.sql` — Location master data (states, districts, and talukas; only 1 sample village `Pune` is seeded in `02-seed.sql`, with manual text-input fallback on `/register`)
4. `06-email-unique-constraint.sql` — Unique constraint on `beneficiary.email`
5. `07-fix-action-taken-column.sql` — `verification_records.action_taken` update
6. `08-add-missing-scheme-application-columns.sql` — Additional `scheme_applications` columns
7. `09-officer-otp-columns.sql` — Officer OTP columns
8. `10-otp-security-columns.sql` — OTP attempt, expiry, and cooldown security columns
9. `11-application-tracking-reference.sql` — `scheme_applications.tracking_reference`
10. `11b-missing-base-tables.sql` — Adds `disbursement_plans`, `disbursement_stages` (pre-Migration-12), `audit_logs`, `budget_allocations`, `eligibility`, and `notifications` (`CREATE TABLE IF NOT EXISTS`)
11. `12-disbursement-treasury-columns.sql` — Adds nullable `treasury_reference_no`, `treasury_mode`, `treasury_status`, `treasury_remarks`, and `uk_disbursement_stages_treasury_ref` to `disbursement_stages`
12. `13-password-reset-tokens.sql` — Adds `beneficiary.token_version` and creates `password_reset_tokens`
13. `14-beneficiary-document-stage-columns.sql` — Adds nullable `application_id` and `stage_number` to `beneficiary_documents`
14. `15-audit-log-nullable-officer.sql` — Makes `audit_logs.officer_id` nullable while preserving `fk_audit_logs_officer` for beneficiary-initiated actions (`STAGE_DOCUMENT_UPLOADED`) *(verified on isolated MySQL `8.0.46`; **not yet applied to Railway production**)*

> Migrations `09`–`15` (and `11b`) are idempotent and safe to run on existing MySQL 8.0+ databases. Non-SQL helper files in `database/init/` (`generate-taluka-sql.py`, `lgd-subdistricts.csv`, `project-districts.txt`) are ignored by the MySQL Docker entrypoint.

---

## Local Development Setup

### Prerequisites

- Java 21+
- Maven 3.9+
- Node.js 18+ (Node 22 used in Docker build) and npm
- MySQL 8.0+

### Run Locally

1. Create `digital_subsidy_grant` and a dedicated user in MySQL 8, then execute the SQL scripts in order (`01` through `15`, including `11b-missing-base-tables.sql`).
2. Create `.env` in the project root from `.env.example` (loaded automatically by `dotenv-java`).
3. Start the backend and frontend in separate terminals:

```bash
# Backend API (http://localhost:8080/api/v1)
mvn spring-boot:run

# Frontend dev server (http://localhost:5173, proxies /api -> localhost:8080)
npm --prefix frontend run dev
```

---

## Cloud Deployment (Railway + Vercel)

DSGP is deployed publicly for internship demonstration:

| Component | Platform | URL | Notes |
|---|---|---|---|
| **Backend API** | Railway (`graceful-endurance` / `production`) | `https://digital-subsidy-grant-platform-production.up.railway.app` | Docker build from `railway-deploy`, non-root `dsgp` PID 1, `SPRING_PROFILES_ACTIVE=prod`, `DB_SSL_MODE=REQUIRED`, `MAIL_PROVIDER=brevo`, `MANAGEMENT_HEALTH_MAIL_ENABLED=false` |
| **Database** | Railway MySQL (`mysql:9`) | Internal private network only | `mysql-volume` (`500 MB`, `/var/lib/mysql`), initialized with all 15 ordered scripts in `database/init/` |
| **Document Storage** | Railway Persistent Volume | Mounted at `/app/uploads` | `500 MB`, `UPLOAD_DIR=/app/uploads`, `RAILWAY_RUN_UID` unset (ownership handled safely by `docker-entrypoint.sh` + `su-exec`) |
| **Frontend SPA** | Vercel (`dsgp-frontend`) | `https://dsgp-frontend.vercel.app` | Root directory `frontend`, `frontend/vercel.json` SPA rewrites, `VITE_API_BASE_URL=https://digital-subsidy-grant-platform-production.up.railway.app/api/v1` |

### Recent Production Hardening Highlights
- **`50ee762`** — Added provider-selectable `EmailDeliveryService` with **Brevo HTTPS API** (`RestClient`) to bypass blocked SMTP port `587`.
- **`b876069`** — Added `docker-entrypoint.sh` + `su-exec` for non-recursive `/app/uploads` ownership initialization while keeping Java running as non-root `dsgp`.
- **`012caff`** — Added automatic manual text-input fallback for the Village field on `/register` when a taluka has zero seeded villages.
- **`5191d5f`** — Gated `<DisbursementAnalyticsPanel />` to `ADMIN`, `FINANCE_APPROVER`, and `DISTRICT_OFFICER` (fixed `FIELD_OFFICER` HTTP `403`).
- **`e1f9144`** — Added class-level `@Transactional(readOnly = true)` to `OwnershipAuthorizationService` (fixed `LazyInitializationException` under `open-in-view=false`).
- **`2043a66`** — Allowed `DISTRICT_REVIEW` alongside `ESCALATED` in `OfficerDashboard` District Approve visibility (matching backend high-score routing).
- **`fde42e9`** — Added `FINANCE_APPROVER` to `PATCH /verification/applications/*/criteria/*` in `SecurityConfig` while preserving strict stage-level checks in `VerificationServiceImpl`.

---

## Docker Deployment (`compose.yaml`)

The repository includes multi-stage builds (`Dockerfile`, `frontend/Dockerfile`), `.dockerignore` files, `frontend/nginx.conf`, and `compose.yaml` with three isolated services:

- **`mysql`** (`mysql:8.0`) — Internal `expose: ["3306"]` only (not published publicly); mounts `mysql_data:/var/lib/mysql` and `./database/init:/docker-entrypoint-initdb.d:ro`; healthcheck via `mysqladmin ping`.
- **`backend`** (`eclipse-temurin:21-jre-alpine`, non-root user `dsgp`) — Runs with `SPRING_PROFILES_ACTIVE=prod`; mounts `dsgp_uploads:/app/uploads`; internal `expose: ["8080"]` only; waits for `mysql` healthy; healthcheck via Actuator.
- **`frontend`** (`nginx:1.27-alpine`) — Built with `VITE_API_BASE_URL=/api/v1`; serves SPA routes (`try_files`) and reverse-proxies `/api/v1/` → `http://backend:8080/api/v1/`; publishes `${FRONTEND_PORT:-80}:80`; waits for `backend` healthy.

```bash
# Validate configuration without printing secrets
docker compose --env-file .env -f compose.yaml config --quiet

# Build backend and frontend images
docker compose --env-file .env -f compose.yaml build

# Start an isolated stack (using a dedicated Compose project name keeps volumes separate)
docker compose -p dsgp-test --env-file .env -f compose.yaml up -d

# Check container health
docker compose -p dsgp-test ps

# Stop and remove the isolated test stack (append -v only if you want to remove its test volumes)
docker compose -p dsgp-test down
```

### Production Profile (`application-prod.properties`)

Activated explicitly with `SPRING_PROFILES_ACTIVE=prod` (never enabled implicitly):

- `spring.jpa.hibernate.ddl-auto=validate` (no automatic schema mutation)
- `spring.jpa.open-in-view=false`
- `spring.jpa.show-sql=false`, SQL formatting/comments disabled
- `sslMode=REQUIRED` on MySQL JDBC URL; `DB_PASSWORD`, `JWT_SECRET`, and `CORS_ALLOWED_ORIGINS` have **no fallback defaults**
- Logging: `root=INFO`, `com.dsgp=INFO`, `org.hibernate.SQL=WARN`, `BasicBinder=OFF`
- DevTools restart and LiveReload disabled
- Multipart upload limits preserved (`5MB` file / `10MB` request)

### Health-Check Endpoint

- **`GET /api/v1/actuator/health`** (or `GET http://localhost/api/v1/actuator/health` behind Nginx)
- Returns `{"status":"UP"}` when healthy. Only `health` and `info` Actuator endpoints are exposed (`show-details=when-authorized`); sensitive `env`/`configprops`/`beans` endpoints are not exposed.

---

## Testing, Lint & Build

```bash
# Backend automated test suite (H2 in-memory — does not touch MySQL)
mvn test

# Frontend unit tests (Node built-in runner)
node --test frontend/src/utils/roleAccess.test.js frontend/src/utils/villageField.test.js frontend/src/utils/notificationState.test.js

# Frontend lint (oxlint)
npm --prefix frontend run lint

# Frontend production build (outputs to frontend/dist)
npm --prefix frontend run build
```

Latest verified results (see [docs/test-report.md](docs/test-report.md) for full details):
- **Backend (`mvn -o test`):** **`459` tests run, `0` failures, `0` errors, `0` skipped** across **`36` test classes** (`BUILD SUCCESS`).
- **Frontend unit tests (`node --test`):** **`21/21` passed** across **`3` test files** (`0` failed).
- **Frontend lint (`oxlint`):** **`0` errors**, `25` pre-existing warnings.
- **Frontend production build (`vite build`):** **PASS**.
- **Isolated MySQL `8.0.46` verification (Docker):** All `16` SQL scripts (`01`–`15`, including `11b`) initialized cleanly (`19` tables), Migration `15` idempotency + `fk_audit_logs_officer` preservation + `officer_id = NULL` beneficiary audit insert passed, and the Stage 2/3 pending-document query passed (including empty-after-verify check).
- **Independent final code review:** **`9.4 / 10`**.
- **Live end-to-end production workflow (prior deployed commits `fde42e9` / `2043a66`):** Verified from Beneficiary Registration (with village fallback) → Brevo HTTPS OTP → Eligibility Scoring → High-Score District Review & Approval → Finance Verification & Approval → Staged Disbursement Plan (`₹6,000.00`) → Mock Treasury Stage 1 Release (`₹2,400.00`, ref `MOCK-TRY-CNWPJCQ7`, `MOCK_CONFIRMED`) → Audit Logs (`3` entries). *(Note: Migration `15` and the new optional email notifications — both defaulted to `false` — have **not** yet been deployed or tested in Railway production.)*

---

## Project Structure

```text
digital-subsidy-grant-platform/
├── Dockerfile                    # Multi-stage Maven → Temurin 21 JRE Alpine (non-root)
├── .dockerignore                 # Excludes secrets, target, uploads, frontend, DB scripts
├── compose.yaml                  # MySQL + Backend + Frontend Compose orchestration
├── .env.example                  # Safe placeholder environment-variable template
├── pom.xml                       # Maven build (Spring Boot 3.3.2, Java 21, Actuator, H2 test)
├── src/main/java/com/dsgp/
│   ├── analytics/                # Regional & fund utilization analytics
│   ├── application/              # Application submission & TrackingReferenceGenerator
│   ├── audit/                    # Immutable audit logging
│   ├── authentication/           # Auth, OTP, password reset, Admin bootstrap & JWT
│   ├── beneficiary/              # Registration, profile, documents, SecurityConfig & Ownership
│   ├── budget/                   # Budget allocation & management (ADMIN)
│   ├── compliance/               # Compliance tracking
│   ├── config/                   # GlobalExceptionHandler & ApiErrorResponse
│   ├── disbursement/             # Staged disbursement, scheduler & PDF/XLSX exports
│   ├── document/                 # Document storage & metadata
│   ├── eligibility/              # Weighted rule-based eligibility scoring engine
│   ├── integration/treasury/     # TreasuryClient interface & MockTreasuryClient simulator
│   ├── location/                 # State → District → Taluka → Village master data
│   ├── notification/             # In-app notifications & AFTER_COMMIT event listener
│   ├── scheme/                   # Scheme master data & admin CRUD
│   └── verification/             # Multi-level verification workflow & PublicTrackingController
├── src/main/resources/
│   ├── application.properties      # Local development defaults
│   └── application-prod.properties # Production profile overrides
├── src/test/java/com/dsgp/       # 36 test classes (unit, controller, security/RBAC, Brevo, H2 JPA)
├── frontend/
│   ├── Dockerfile                # Multi-stage Node 22 → Nginx 1.27 Alpine
│   ├── .dockerignore
│   ├── nginx.conf                # SPA fallback & /api/v1/ reverse proxy
│   └── src/                      # React 19 + Vite 8 application (centralized api.js)
├── database/init/                # Schema, seed & idempotent SQL migrations (01–15, incl. 11b)
└── docs/
    ├── architecture/             # Architecture & design specifications
    └── test-report.md            # Automated test & live production verification report
```

---

## Known Limitations

- **Simulated Treasury only:** No integration with real banks, PFMS, DBT, or government Treasury systems; no real funds are transferred.
- **Limited village seed data:** Only `Pune` (`Maharashtra → Pune → Haveli`) is seeded in `villages`; all other talukas rely on the manual Village text-input fallback on `/register`.
- **Single-replica local/volume uploads:** Production uploads persist on a single Railway volume at `/app/uploads`; multi-replica horizontal scaling would require S3-compatible object storage.
- **Brevo free-tier deliverability:** Single Sender Verification allows sending without a custom domain (`300` emails/day), though using a free `@gmail.com` sender can trigger DMARC spam filtering compared to a custom domain with SPF/DKIM.
- **Global `FINANCE_APPROVER` role:** Not state-scoped (`officers` has no `state` column); multi-state tenant isolation would require a schema & authorization update.
- **Audit log scope:** `audit_logs` currently records application submissions and disbursement/compliance actions, not `ADMIN` officer/scheme/budget configuration edits or logins.
- **No Flyway/Liquibase:** Schema initialization and upgrades use ordered idempotent SQL scripts in `database/init/`.

---

## Attribution

Developed as part of the **Infosys Springboard** internship program.
