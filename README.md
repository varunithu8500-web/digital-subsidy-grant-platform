# Digital Subsidy & Grant Administration Platform (DSGP)

An **Infosys Springboard internship project** — a full-stack web platform for administering government subsidy and grant schemes across the complete lifecycle: beneficiary registration and email OTP verification, automated eligibility scoring, multi-level verification (**Field Officer → District Officer → Finance Approver**), staged fund disbursement with **simulated Mock Treasury integration**, compliance tracking, regional analytics with PDF/Excel export, automatic in-app notifications, and privacy-safe public application tracking.

> **Academic / Internship Disclaimer:** This platform is a demonstration/academic application. It integrates with a **local Mock Treasury simulator only** (`MOCK-TRY-XXXXXXXX`) — it does **not** connect to real banks, PFMS, DBT, or government Treasury systems, does **not** transfer real funds, and is **not** publicly deployed or production-certified with HTTPS.

---

## Technology Stack

| Layer | Technology |
|-------|-----------|
| **Backend** | Java 21, Spring Boot 3.3.2, Spring Security, Spring Data JPA / Hibernate, Spring Boot Actuator |
| **Frontend** | React 19, Vite 8, React Router 7 |
| **Database** | MySQL 8.0 (`digital_subsidy_grant`); H2 2.2.224 in-memory for isolated automated tests |
| **Containerization** | Docker (multi-stage builds), Docker Compose, Nginx 1.27 Alpine (SPA fallback & reverse proxy) |
| **Security** | HS256 JWT (JJWT 0.12.5) with `tokenVersion` revocation, BCrypt hashing, stateless sessions, env-backed CORS |
| **Email / OTP** | Spring Mail (SMTP with STARTTLS), `dotenv-java` local `.env` loader |
| **Reporting** | Apache POI 5.3.0 (`.xlsx`), OpenPDF 2.0.3 (`.pdf`) |
| **Build / Lint** | Maven (backend), `oxlint` (frontend) |

---

## Key Features & Five User Roles

| Role | Responsibilities |
|------|-----------------|
| **`BENEFICIARY`** | Self-registration with email OTP, password reset, profile management, scheme discovery, eligibility scoring, document upload/download, application submission/resubmission, private & public tracking, in-app notifications |
| **`FIELD_OFFICER`** | District-scoped ground verification, criteria review, document verification, request correction, field approve/reject, escalate to District Officer |
| **`DISTRICT_OFFICER`** | District-scoped review, district approve/reject, audit log & analytics read access |
| **`FINANCE_APPROVER`** | Cross-district final approval/rejection, disbursement plan & stage verification, simulated Mock Treasury release (including `APPROVED` applications), audit & analytics access |
| **`ADMIN`** | Officer lifecycle management, budget allocation management, scheme CRUD, full audit log & analytics access |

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
- Uses pessimistic row locking (`findByIdForUpdate`) and a unique DB constraint (`uk_disbursement_stages_treasury_ref`) to prevent duplicate releases.

---

## Authentication, Security & Audit

- **Authentication enforcement:** `app.security.require-authentication` defaults to `true` across code (`SecurityConfig`, `OwnershipAuthorizationService`), `application.properties`, and `application-prod.properties`.
- **JWT & immediate revocation:** Stateless HS256 JWTs (`JJWT 0.12.5`). `JwtService` fails fast at startup if `JWT_SECRET` is missing, placeholder, invalid Base64, or shorter than 256 bits. Successful password resets increment `beneficiary.token_version`, immediately revoking previously issued beneficiary JWTs.
- **OTP security:** BCrypt-hashed OTPs with expiry, 5-attempt lockout, 60-second resend cooldown, and single-use validation for registration, login, officer second-factor login, and forgot-password flows (`password_reset_tokens`).
- **RBAC & ownership protection:** URL-level role checks (`SecurityConfig`), beneficiary ownership/IDOR guards (`OwnershipAuthorizationService`), and live district scoping for `FIELD_OFFICER` and `DISTRICT_OFFICER`.
- **Environment-backed CORS:** `app.cors.allowed-origins` (`CORS_ALLOWED_ORIGINS`) supports comma-separated origins (trimmed and deduplicated) with credentials enabled; no wildcard origins.
- **Trusted audit logging:** Sensitive officer actions record immutable entries in `audit_logs` using authenticated principal identity.
- **Frontend session isolation:** Beneficiary and officer JWTs are stored separately in `sessionStorage`, attached via `authFetch()`, and used for protected downloads (`downloadProtectedFile()`).

### Application Tracking & Notifications

- **Public tracking (`GET /api/v1/public/tracking/{reference}`):** Uses CSPRNG `DSGP-...` tracking references and returns only non-PII status fields; unknown/malformed references return a uniform `404`.
- **Private tracking (`GET /api/v1/verification/applications/{id}`):** Requires authentication and ownership/district authorization.
- **Automatic in-app notifications:** Transactional `AFTER_COMMIT` listener (`WorkflowNotificationListener`) creates notifications for application submit/resubmit, correction requests, field/district/finance decisions, and successful disbursement stage releases.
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

# SMTP / Email (missing credentials do not block startup, but OTP/reset emails fail at runtime)
SMTP_HOST=smtp.gmail.com
SMTP_PORT=587
SMTP_USER=YOUR_SMTP_USER_HERE
SMTP_PASSWORD=YOUR_SMTP_APP_PASSWORD_HERE
OTP_FROM_ADDRESS=YOUR_FROM_ADDRESS_HERE

# Optional: bootstraps initial ADMIN account on a fresh DB when password is set
ADMIN_BOOTSTRAP_USERNAME=admin
ADMIN_BOOTSTRAP_EMAIL=admin@dsgp.gov.in
ADMIN_BOOTSTRAP_PASSWORD=YOUR_STRONG_ADMIN_PASSWORD_HERE
```

---

## Database Initialization & Migrations (`database/init/`)

Scripts execute in lexicographical order on a **fresh, empty** MySQL 8.0 database:

1. `01-schema.sql` — Core baseline schema (12 tables)
2. `02-seed.sql` — `SET NAMES utf8mb4;` + scheme master data (`PM-KISAN`, `NSP`, `PMEGP`) and demo officer accounts *(change default passwords before any real use)*
3. `03-locations.sql`, `04-locations-complete.sql`, `05-new-district-talukas.sql` — Location master data (`State → District → Taluka → Village`)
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

> Migrations `09`–`14` (and `11b`) are idempotent and safe to run on existing MySQL 8.0 databases. Non-SQL helper files in `database/init/` (`generate-taluka-sql.py`, `lgd-subdistricts.csv`, `project-districts.txt`) are ignored by the MySQL Docker entrypoint.

---

## Local Development Setup

### Prerequisites

- Java 21+
- Maven 3.9+
- Node.js 18+ (Node 22 used in Docker build) and npm
- MySQL 8.0+

### Run Locally

1. Create `digital_subsidy_grant` and a dedicated user in MySQL 8, then execute the SQL scripts in order (`01` through `14`).
2. Create `.env` in the project root from `.env.example` (loaded automatically by `dotenv-java`).
3. Start the backend and frontend in separate terminals:

```bash
# Backend API (http://localhost:8080/api/v1)
mvn spring-boot:run

# Frontend dev server (http://localhost:5173, proxies /api -> localhost:8080)
npm --prefix frontend run dev
```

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

# Frontend lint (oxlint)
npm --prefix frontend run lint

# Frontend production build (outputs to frontend/dist)
npm --prefix frontend run build
```

Latest verified results in this workspace:
- **Backend:** `432` tests run, `0` failures, `0` errors, `0` skipped (`BUILD SUCCESS`).
- **Frontend lint:** `0` errors, `25` pre-existing warnings (`oxlint`).
- **Docker build & `dsgp-test` stack:** Both images built cleanly; `mysql` and `backend` reported `healthy`, `GET /api/v1/actuator/health` returned `{"status":"UP"}`, and unauthenticated `GET /api/v1/applications` returned HTTP `401`.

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
│   ├── authentication/           # Auth, OTP, password reset, Admin bootstrap, JWT & Ownership
│   ├── beneficiary/              # Registration, profile, documents & SecurityConfig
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
├── src/test/java/com/dsgp/       # 32 test classes (unit, controller, security/RBAC, H2 JPA)
├── frontend/
│   ├── Dockerfile                # Multi-stage Node 22 → Nginx 1.27 Alpine
│   ├── .dockerignore
│   ├── nginx.conf                # SPA fallback & /api/v1/ reverse proxy
│   └── src/                      # React 19 + Vite 8 application (centralized api.js)
├── database/init/                # Schema, seed & idempotent SQL migrations (01–14)
└── docs/architecture/            # Architecture & design specifications
```

---

## Known Limitations

- **Simulated Treasury only:** No integration with real banks, PFMS, DBT, or government Treasury systems; no real funds are transferred.
- **No public HTTPS deployment:** Docker Compose serves HTTP on port `80` locally; public hosting requires an external TLS reverse proxy/load balancer.
- **Local upload storage:** Documents persist via the `dsgp_uploads` volume on a single host; multi-replica deployments would require cloud object storage.
- **Demo SMTP defaults:** Gmail SMTP is suitable for academic/demo OTP delivery; high-volume production requires a transactional email provider with a verified sender domain.
- **No Flyway/Liquibase:** Schema initialization and upgrades use ordered idempotent SQL scripts in `database/init/`.

---

## Attribution

Developed as part of the **Infosys Springboard** internship program.
