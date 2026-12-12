# ResolveX – Intelligent Enterprise Service Management Platform

ResolveX is a full-stack enterprise service management and IT ticketing platform built with **Java 21, Spring Boot 3, Spring Security, JWT, PostgreSQL, Flyway, WebSocket (STOMP), React 19, TypeScript, Vite, and Tailwind CSS v4**.

It enables organizations to intake, prioritize, route, track, and audit customer complaints, employee requests, and internal IT incidents under configurable Service-Level Agreements (SLAs) with role-isolated workspaces and live telemetry dashboards.

> **Architecture Scope Note:** ResolveX is engineered as a **single-organization modular monolith** with department- and team-level isolation (`ADMIN`, `MANAGER`, `EMPLOYEE`, `CUSTOMER`). It does **not** implement multi-tenant database partitioning.

---

## 1. Problem Statement

Growing engineering and IT support organizations frequently rely on ad-hoc email threads or disconnected spreadsheets to manage service requests. This creates critical operational blind spots:
- Tickets are manually triaged without visibility into agent workload, causing uneven queues.
- SLA response and resolution deadlines are missed without proactive escalation alerts.
- Internal technical notes and customer communications become mixed, creating security and privacy risks.
- Leadership lacks accurate, database-backed visibility into backlog health, overdue tickets, and team capacity.

---

## 2. Objectives

- Centralize incident, request, and complaint workflows inside a structured role-based web platform.
- Enforce strict backend authorization across all REST endpoints, file attachments, and WebSocket channels.
- Automate initial ticket assignment transparently using deterministic workload balancing.
- Continuously monitor SLA deadlines and escalate overdue tickets to department managers.
- Provide real-time user-scoped notifications, searchable self-service Knowledge Base articles, and an immutable audit trail.

---

## 3. Main Features

- **Role-Based Access Control (RBAC) & IDOR Protection:** Backend enforcement via Spring Security (`@EnableMethodSecurity`, `@PreAuthorize`) and service-layer ownership/department checks across 4 roles (`ADMIN`, `MANAGER`, `EMPLOYEE`, `CUSTOMER`).
- **Secure Production Provisioning:** Production Flyway migrations contain **zero** demo users or default passwords. The first production administrator is provisioned explicitly via environment variables or one-shot CLI mode with strict password complexity checks.
- **Full Ticket Lifecycle & State Machine:** Ticket creation, editing, manual/auto assignment, validated status transitions (`OPEN`, `ASSIGNED`, `IN_PROGRESS`, `ON_HOLD`, `RESOLVED`, `CLOSED`, `REOPENED`), public vs. internal staff comments, secure file attachment upload & download (`10MB` max, extension allowlist, path-traversal protection), and field-level audit history.
- **Deterministic Automated Assignment Engine:** Rule-based routing that selects the active `EMPLOYEE` in the target team (or category's department) with the lowest active ticket count, breaking ties deterministically by lowest user ID.
- **SLA Policy & Escalation Monitor:** Priority-based SLA deadlines (`CRITICAL`, `HIGH`, `MEDIUM`, `LOW`) checked every 60 seconds by an idempotent scheduled job (`SlaService`) that flags overdue tickets, creates level-1 escalations, and notifies assigned agents and department managers.
- **Authenticated Real-Time Notifications:** STOMP over WebSocket (`/ws`) secured with JWT authentication on `CONNECT` and user-channel verification on `SUBSCRIBE` (`/topic/notifications/{userId}`), backed by PostgreSQL/H2 persistence and REST fallback.
- **AI-Assisted Ticket Triage (Optional External LLM + Local Heuristic Fallback):** Analyzes ticket title/description via Google Gemini API when `GEMINI_API_KEY` is set, and falls back transparently to an embedded keyword heuristic classifier with Knowledge Base recommendations when unconfigured.
- **Self-Service Knowledge Base & Audit Trail:** Markdown/text articles with published/draft isolation, search, view counters, and immutable compliance audit logging (`AuditLog`).

---

## 4. User Roles and Permissions

| Role | Scope & Permissions |
| :--- | :--- |
| **ADMIN** | Full system governance: manage/provision staff accounts & roles, manage teams & categories, configure SLA policies, view all tickets, access global analytics, and inspect audit logs. |
| **MANAGER** | Departmental scope: view & reassign department tickets, manage team pod rosters, review active SLA escalations, publish/edit Knowledge Base articles, and view department analytics. |
| **EMPLOYEE** | Assigned work scope: view tickets assigned to or created by them, update work status (`IN_PROGRESS`, `ON_HOLD`, `RESOLVED`), add public/internal comments, upload/download attachments, and track SLA deadlines. |
| **CUSTOMER** | Self-service scope: public sign-up provisions `CUSTOMER` accounts only; create tickets, view/comment/attach files strictly on own tickets, track resolution status, and reopen or close own `RESOLVED` tickets. |

---

## 5. Technology Stack

| Layer | Technologies |
| :--- | :--- |
| **Backend** | Java 21 (bytecode target), Spring Boot 3.4.3, Spring Security 6, JJWT 0.12.6, Spring Data JPA, Hibernate, WebSocket / STOMP, Flyway, SpringDoc OpenAPI 2.8.5 |
| **Frontend** | React 19, TypeScript, Vite 8, Tailwind CSS v4, React Router v7, Axios, Recharts, Lucide React, `@stomp/stompjs`, `sockjs-client` |
| **Database** | PostgreSQL 16 (Docker / Production), H2 In-Memory in PostgreSQL compatibility mode (Local dev / JUnit tests) |
| **Testing** | JUnit 5, Mockito, Spring Boot Test (`MockMvc` & live `WebSocketStompClient`), TypeScript (`tsc -b`), `oxlint` |
| **Containerization** | Docker, multi-stage Dockerfiles, Docker Compose, Nginx reverse proxy |

---

## 6. Architecture Overview

ResolveX follows a **Controller → Service → Repository** layered modular monolith architecture:

```
┌─────────────────────────┐      HTTP / REST (/api/*)       ┌──────────────────────────────────┐
│  React + TypeScript SPA │ ──────────────────────────────► │  Spring Boot 3.4 REST API        │
│  (Vite Dev / Nginx)     │ ◄────────────────────────────── │  (SecurityFilterChain + JwtUtils) │
│                         │      STOMP / SockJS (/ws)       │                                  │
│  • Role Dashboards      │ ◄═════════════════════════════► │  • TicketService / Assignment    │
│  • Ticket Workspace     │   JWT-authenticated personal    │  • SlaService (@Scheduled)       │
│  • Admin / Ops Consoles │   /topic/notifications/{userId} │  • DashboardService / Audit      │
└─────────────────────────┘                                 └────────────────┬─────────────────┘
                                                                             │ Spring Data JPA
                                                                             ▼
                                                            ┌──────────────────────────────────┐
                                                            │  PostgreSQL 16 (Flyway V1–V5)    │
                                                            │  or H2 In-Memory (local/test)    │
                                                            └──────────────────────────────────┘
```

---

## 7. Database Design & Migration Strategy

Flyway manages production PostgreSQL migrations cleanly with **complete separation from demo data**:
- [`V1__init_schema.sql`](backend/src/main/resources/db/migration/V1__init_schema.sql): Creates all 16 relational tables, foreign keys, unique constraints, and performance indexes.
- [`V3__seed_reference_data.sql`](backend/src/main/resources/db/migration/V3__seed_reference_data.sql): Idempotently seeds **reference metadata only** (`roles`, `departments`, `teams`, `categories`, `sla_policies`) and synchronizes PostgreSQL `BIGSERIAL` sequences. **Zero demo users or sample tickets are inserted.**
- [`V4__disable_legacy_demo_accounts.sql`](backend/src/main/resources/db/migration/V4__disable_legacy_demo_accounts.sql): Forward-hardening migration for existing installations that previously ran legacy `V2`: safely sets `active = FALSE` on legacy demo accounts still carrying publicly documented demo password hashes without deleting any user rows or affecting accounts with custom passwords.
- [`V5__add_bootstrap_locks_table.sql`](backend/src/main/resources/db/migration/V5__add_bootstrap_locks_table.sql): Creates the singleton `bootstrap_locks` table and `INITIAL_ADMIN_PROVISION` lock row used by `AdminProvisioningService` (`PESSIMISTIC_WRITE` / `SELECT ... FOR UPDATE`) to serialize initial administrator creation across concurrent backend instances.
- [`db/demo/demo_seed.sql`](backend/src/main/resources/db/demo/demo_seed.sql): Stored outside `db/migration` strictly for offline reference; local demo seeding is handled in-memory by `DataSeeder` (`@Profile("!prod")`).

### Core Tables & Relationships
- `roles` (1) ──< `users` (N): RBAC role assignment (`ADMIN`, `MANAGER`, `EMPLOYEE`, `CUSTOMER`)
- `departments` (1) ──< `teams` (N), `categories` (N), `users` (N)
- `teams` (M) ──< `team_members` >── (N) `users` (`UNIQUE(team_id, user_id)`)
- `tickets`: Central entity referencing `categories`, `users` (`created_by_id`, `assigned_to_id`), and `teams`, indexed on `status`, `priority`, `assigned_to_id`, `created_by_id`, and `created_at`
- `ticket_comments`, `ticket_history`, `ticket_attachments`, `assignments`, `sla_escalations`: Cascading child records (`ON DELETE CASCADE` on `ticket_id`)
- `sla_policies`: Unique policy rules per `TicketPriority`
- `notifications`: User-targeted persistent alerts indexed on `(user_id, is_read)`
- `knowledge_articles`: Categorized self-service documentation
- `audit_logs`: Append-only compliance event log indexed on `created_at`

---

## 8. Folder Structure

```
ResolveX/
├── backend/
│   ├── src/
│   │   ├── main/java/com/resolvex/
│   │   │   ├── config/          # DataSeeder (!prod), AdminProvisioningRunner, ProductionSecurityGuard, OpenApiConfig
│   │   │   ├── controller/      # REST API controllers (Auth, Ticket, User, Dashboard, SLA, KB, etc.)
│   │   │   ├── dto/             # Validated request/response DTO contracts
│   │   │   ├── entity/          # JPA domain entities
│   │   │   ├── enums/           # RoleName, TicketPriority, TicketStatus, AssignmentType, NotificationType
│   │   │   ├── exception/       # GlobalExceptionHandler & custom domain exceptions
│   │   │   ├── repository/      # Spring Data JPA repositories & aggregate queries
│   │   │   ├── security/        # JwtUtils, SecurityConfig, AuthTokenFilter, UserPrincipal
│   │   │   ├── service/         # Business services (Ticket, User, AdminProvisioning, SLA, Assignment, AI, Audit)
│   │   │   ├── specification/   # Dynamic JPA Criteria filters with RBAC scoping
│   │   │   └── websocket/       # STOMP broker & JWT ChannelInterceptor
│   │   ├── main/resources/
│   │   │   ├── application.yml
│   │   │   ├── application-local.yml
│   │   │   ├── db/migration/    # Production Flyway migrations (V1, V3, V4, V5 — NO demo users)
│   │   │   └── db/demo/         # Offline demo SQL reference (never executed by Flyway)
│   │   └── test/                # JUnit 5, Mockito & SpringBootTest integration suite
│   ├── Dockerfile
│   └── pom.xml
├── frontend/
│   ├── src/
│   │   ├── components/          # ErrorBoundary, Navbar, Sidebar, Modal, Badges, ProtectedRoute
│   │   ├── context/             # AuthContext, NotificationContext
│   │   ├── layouts/             # MainLayout (responsive drawer), AuthLayout
│   │   ├── pages/               # 19 role-aware views
│   │   ├── services/            # Axios REST clients & authenticated WebSocket client
│   │   └── types/               # TypeScript interfaces
│   ├── Dockerfile
│   ├── nginx.conf
│   └── package.json
├── docker-compose.yml
├── .env.example
├── LICENSE                      # Apache License 2.0
└── README.md
```

---

## 9. API Documentation

Interactive Swagger UI is exposed when the backend is running:
- **Swagger UI:** `http://localhost:8088/swagger-ui.html`
- **OpenAPI JSON:** `http://localhost:8088/v3/api-docs`

### Key REST Endpoints

| Method | Endpoint | Description | Access |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/auth/login` | Authenticate and receive JWT token | Public |
| `POST` | `/api/auth/register` | Public self-registration (always `CUSTOMER`) | Public |
| `GET` | `/api/auth/me` | Fetch authenticated user profile | Authenticated |
| `PUT` | `/api/auth/profile` | Update own profile | Authenticated |
| `POST` | `/api/auth/change-password` | Change own password | Authenticated |
| `GET` | `/api/users` | List all users | `ADMIN`, `MANAGER` |
| `POST` | `/api/users` | Provision staff or customer user | `ADMIN` |
| `PATCH` | `/api/users/{id}/role` | Update user role/department | `ADMIN` |
| `PATCH` | `/api/users/{id}/toggle-active` | Activate/deactivate account | `ADMIN` |
| `GET` | `/api/tickets` | Role-scoped search, filter, sort & paginate | Authenticated |
| `POST` | `/api/tickets` | Create ticket with SLA calculation & auto-routing | Authenticated |
| `GET` | `/api/tickets/{id}` | Ticket detail (comments, history, attachments) | Authorized Role/Owner |
| `PUT` | `/api/tickets/{id}` | Update permitted ticket fields | Authorized Role/Owner |
| `PATCH` | `/api/tickets/{id}/status` | Role- & workflow-validated status transition | Authorized Role/Owner |
| `POST` | `/api/tickets/{id}/assign` | Manual or auto-engine assignment | `ADMIN`, `MANAGER` |
| `POST` | `/api/tickets/{id}/comments` | Add public comment or internal staff note | Authorized Role/Owner |
| `POST` | `/api/tickets/{id}/attachments` | Upload validated attachment (`<= 10MB`) | Authorized Role/Owner |
| `GET` | `/api/tickets/{id}/attachments/{attId}` | Download attachment securely | Authorized Role/Owner |
| `GET` | `/api/dashboard/{role}` | Role-scoped analytics (`/admin`, `/manager`, `/employee`, `/customer`) | Matching Role |
| `GET` / `PUT` | `/api/sla/policies` | View (`Authenticated`) / update (`ADMIN`) SLA rules | Role-scoped |
| `GET` | `/api/sla/escalations` | View active SLA breach escalations | `ADMIN`, `MANAGER` |
| `GET` / `POST` / `PUT` | `/api/knowledge-base` | Search/view published articles; publish/edit (`ADMIN`, `MANAGER`) | Role-scoped |
| `GET` / `PATCH` | `/api/notifications/**` | Fetch user alerts and mark read/unread | Authenticated Owner |
| `GET` | `/api/audit-logs` | View paginated system compliance audit logs | `ADMIN` |
| `POST` | `/api/ai/analyze-ticket` | Ticket classification & KB recommendations | Authenticated |
| `GET` | `/api/health` | Service liveness check | Public |

---

## 10. Local Development & Demo Setup (College / Evaluation)

### Prerequisites
- **Java 21+** (`java -version`)
- **Apache Maven 3.9+** (`mvn -v`)
- **Node.js 20+** and **npm** (`node -v`)

### 1. Start the Backend (Local H2 In-Memory Mode)
The `local` profile starts with an embedded H2 database (`create-drop`) and runs `DataSeeder` to populate 11 demo users, 4 teams, categories, SLA policies, 4 KB articles, and 20 sample tickets:
```bash
cd backend
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```
Backend API runs at `http://localhost:8088`.

### 2. Start the Frontend
In a separate terminal:
```bash
cd frontend
npm install
npm run dev
```
Open `http://localhost:5173` in your browser.

### Local Demo Credentials (`SPRING_PROFILES_ACTIVE=local` ONLY)

All local H2 demo accounts are initialized **only in `local` mode** with password **`Password@123`**:

| Role | Username | Email | Scope |
| :--- | :--- | :--- | :--- |
| **ADMIN** | `admin` | `admin@resolvex.com` | Full system administration |
| **MANAGER** | `manager.it` | `manager.it@resolvex.com` | Information Technology department |
| **MANAGER** | `manager.ops` | `manager.ops@resolvex.com` | Operations & Support department |
| **EMPLOYEE** | `tech.john` | `tech.john@resolvex.com` | Infrastructure & Helpdesk (IT) |
| **EMPLOYEE** | `tech.sarah` | `tech.sarah@resolvex.com` | Network & Helpdesk (IT) |
| **EMPLOYEE** | `tech.alex` | `tech.alex@resolvex.com` | Operations & Support |
| **EMPLOYEE** | `tech.emma` | `tech.emma@resolvex.com` | Operations & Support |
| **EMPLOYEE** | `tech.michael` | `tech.michael@resolvex.com` | Engineering & DevOps |
| **CUSTOMER** | `customer.alice` | `customer.alice@acme.com` | Acme Corp requester |
| **CUSTOMER** | `customer.bob` | `customer.bob@globex.com` | Globex requester |
| **CUSTOMER** | `customer.charlie` | `customer.charlie@initech.com` | Initech requester |

---

## 11. Production Setup & Secure Administrator Provisioning

When running with `prod` (PostgreSQL / Docker Compose):
- **Demo seeding is permanently disabled** (`DataSeeder` is `@Profile("!prod")` and `docker-compose.yml` locks `APP_SEED_ENABLED="false"`).
- **Flyway runs `V1`, `V3`, `V4`, and `V5`**, creating schema + reference categories/roles/teams/SLA policies + singleton `bootstrap_locks` without any users or passwords.
- **`ProductionSecurityGuard`** automatically deactivates any legacy demo accounts found retaining `Password@123`.
- **Mandatory secrets:** `DB_USER`, `DB_PASSWORD`, and `JWT_SECRET` (minimum 32 bytes / 256 bits) must be set via `.env` or environment variables—startup fails securely otherwise.

### Initial Setup
1. Copy the template and configure strong credentials:
   ```bash
   cp .env.example .env
   # Generate a 256-bit+ secret, e.g.: openssl rand -base64 48
   ```
2. **Provision the First Administrator (choose either method):**
   - **Method A (First-Boot Environment Variables):** Set `APP_BOOTSTRAP_ADMIN_USERNAME`, `APP_BOOTSTRAP_ADMIN_EMAIL`, and `APP_BOOTSTRAP_ADMIN_PASSWORD` (minimum 12 characters with uppercase, lowercase, digit, and symbol; `Password@123` is rejected) in `.env`, start the stack with `docker compose up --build -d`, then remove the `APP_BOOTSTRAP_ADMIN_*` lines from `.env` and restart.
   - **Method B (One-Shot CLI Mode):** Run the provisioning runner once and exit immediately without exposing any web endpoint:
     ```bash
     docker compose run --rm \
       -e APP_BOOTSTRAP_ADMIN_USERNAME=sysadmin \
       -e APP_BOOTSTRAP_ADMIN_EMAIL=sysadmin@example.com \
       -e APP_BOOTSTRAP_ADMIN_PASSWORD="Your_Strong_12+_Char_Password!" \
       backend --resolvex.provision-admin-only=true --spring.main.web-application-type=none
     ```
   - Once at least one `ADMIN` exists in the database, bootstrap provisioning becomes a permanent no-op. Additional `MANAGER` and `EMPLOYEE` accounts are created securely inside the UI (**User Directory → Provision Staff Account**) or via `POST /api/users` by an authenticated `ADMIN`.

---

## 12. Testing Instructions & Verified Results

### Backend Test Suite (Maven / JUnit 5 / Mockito / SpringBootTest)
```bash
cd backend
mvn clean test "-Dspring.profiles.active=test"
```
**Observed Result:** `Tests run: 30, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
- `AssignmentEngineTest` (3 tests): lowest active workload selection, deterministic ID tie-breaking, empty candidate handling.
- `AuthenticationTest` (5 tests): BCrypt hashing/verification, JWT signing & claim parsing, tampered token rejection, fail-fast on missing/short `JWT_SECRET` in `prod`.
- `LocalDemoProfileTest` (1 test): boots `local` profile on H2, verifies `DataSeeder` populates demo accounts and 20 tickets, and confirms `POST /api/auth/login` succeeds for `admin` and `customer.alice`.
- `ProductionSecurityAndProvisioningTest` (9 tests): verifies bootstrap skips cleanly when unconfigured, rejects weak/`Password@123` passwords, verifies an active admin blocks additional bootstrap provisioning, verifies the `V2`+`V4` inactive legacy `admin` upgrade scenario allows provisioning a new active admin without reactivating the legacy record, verifies concurrent provisioning across independent `AdminProvisioningService` instances with distinct credentials creates only one active admin, verifies `PESSIMISTIC_WRITE` DB row lock blocks competing transactions until commit, verifies failed provisioning releases the DB lock on rollback, verifies `ProductionSecurityGuard`, and asserts `V1`/`V3`/`V4`/`V5` migration invariants with `V2` excluded from `db/migration`.
- `ResolveXIntegrationTest` (4 tests): unauthenticated `401` checks, forced-`CUSTOMER` public registration, Admin-only staff creation, full E2E workflow + IDOR guards + SLA escalation + attachment upload/download + KB draft isolation + role dashboards + audit logs.
- `SlaServiceTest` (2 tests): policy due-date calculation and fallback defaults.
- `TicketStatusTransitionTest` (4 tests): valid status transitions, invalid transition rejection, customer restriction enforcement.
- `WebSocketSecurityIntegrationTest` (2 tests): live embedded Tomcat STOMP WebSocket checks verifying unauthenticated `CONNECT` rejection, private `/topic/notifications/{userId}` delivery, and cross-user subscription isolation.

### Frontend Checks (Lint, TypeScript & Production Build)
```bash
cd frontend
npm run lint
npm run build
```
**Observed Result:** `oxlint`: `0` errors (`2` non-blocking Fast-Refresh `only-export-components` warnings); `tsc -b && vite build`: succeeded cleanly (`dist/` bundle generated).

### Docker & Live Browser Limitations
- `docker compose config -q` validated cleanly (exit code `0`).
- Live Docker Compose container startup against PostgreSQL 16, multi-process PostgreSQL bootstrap lock contention testing, and interactive Chrome DevTools browser walkthrough remain **NOT TESTED** in this environment because `com.docker.service` was stopped (requires Windows elevation) and no local PostgreSQL service or active Chrome remote debugging session was available.

---

## 13. Screenshots

*Screenshots are pending and will be added once captured from a live local or Docker session:*
- `[Pending Screenshot: Login & Quick Demo Role Selector]`
- `[Pending Screenshot: Executive Admin Dashboard]`
- `[Pending Screenshot: Ticket Detail View (Comments, Attachments, Audit Timeline)]`
- `[Pending Screenshot: SLA Policies & Active Breach Escalations]`

---

## 14. Future Improvements

- SMTP email integration for password recovery and external SLA breach notifications.
- Automated Testcontainers PostgreSQL CI pipeline executing Flyway migrations on every commit.
- Frontend component/E2E test coverage using Vitest / Playwright and route-based code splitting.
- Full CRUD administrative UI for Departments and Ticket Categories.

---

## 15. License

This project is licensed under the **Apache License 2.0** — see the [`LICENSE`](./LICENSE) file for details.
