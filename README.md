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
| **Testing** | JUnit 5, Mockito, Spring Boot Test (`MockMvc`), TypeScript (`tsc -b`), `oxlint` |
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
                                                            │  PostgreSQL 16 (+ Flyway V1/V2)  │
                                                            │  or H2 In-Memory (local/test)    │
                                                            └──────────────────────────────────┘
```

---

## 7. Database Design

Flyway manages schema creation ([`V1__init_schema.sql`](backend/src/main/resources/db/migration/V1__init_schema.sql)) and baseline demo seed data ([`V2__seed_data.sql`](backend/src/main/resources/db/migration/V2__seed_data.sql)).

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
│   │   │   ├── config/          # DataSeeder (local/dev only), OpenApiConfig
│   │   │   ├── controller/      # REST API controllers (Auth, Ticket, User, Dashboard, SLA, KB, etc.)
│   │   │   ├── dto/             # Validated request/response DTO contracts
│   │   │   ├── entity/          # JPA domain entities
│   │   │   ├── enums/           # RoleName, TicketPriority, TicketStatus, AssignmentType, NotificationType
│   │   │   ├── exception/       # GlobalExceptionHandler & custom domain exceptions
│   │   │   ├── repository/      # Spring Data JPA repositories & aggregate queries
│   │   │   ├── security/        # JwtUtils, SecurityConfig, AuthTokenFilter, UserPrincipal
│   │   │   ├── service/         # Business services (Ticket, User, Team, SLA, Assignment, AI, Audit)
│   │   │   ├── specification/   # Dynamic JPA Criteria filters with RBAC scoping
│   │   │   └── websocket/       # STOMP broker & JWT ChannelInterceptor
│   │   ├── main/resources/
│   │   │   ├── application.yml
│   │   │   ├── application-local.yml
│   │   │   └── db/migration/    # V1__init_schema.sql & V2__seed_data.sql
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

## 10. Installation & Local Development Setup

### Prerequisites
- **Java 21+** (`java -version`)
- **Apache Maven 3.9+** (`mvn -v`)
- **Node.js 20+** and **npm** (`node -v`)

### 1. Start the Backend (Local H2 In-Memory Mode)
The `local` profile starts with an embedded H2 database (`create-drop`) and seeds demo users, teams, SLA policies, and 20 sample tickets via `DataSeeder`:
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

---

## 11. Environment Setup (PostgreSQL / Production)

When running outside `local` or `test` profiles (such as `prod`), ResolveX **requires** database credentials and a cryptographically strong `JWT_SECRET` (minimum 32 bytes / 256 bits) to be supplied via environment variables—startup fails securely if `JWT_SECRET` is missing or too short.

1. Copy the template:
   ```bash
   cp .env.example .env
   ```
2. Edit `.env` and replace all placeholder values with strong credentials (for example, generate `JWT_SECRET` with `openssl rand -base64 48`). Never commit `.env`.

---

## 12. Docker Compose Setup

```bash
# Ensure .env is configured first (required for DB_USER, DB_PASSWORD, JWT_SECRET)
docker compose up --build
```

Services started:
- **PostgreSQL 16:** `localhost:5432` (persistent `pgdata` volume + `pg_isready` health check)
- **Backend API:** `http://localhost:8088` (non-root container, Flyway migrations, `/api/health` health check, persistent `uploads` volume)
- **Frontend Web (Nginx):** `http://localhost:3000` (proxies `/api/*` and `/ws/*` WebSocket upgrades to backend)

---

## 13. Demo Credentials (Local / Evaluation Only)

When running with `SPRING_PROFILES_ACTIVE=local` (`DataSeeder` enabled) or with the evaluation seed migration [`V2__seed_data.sql`](backend/src/main/resources/db/migration/V2__seed_data.sql), the following demo accounts use password **`Password@123`**:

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

> **Security Reminder:** Rotate or remove seeded demo accounts before deploying to any public or production environment.

---

## 14. Testing Instructions & Verified Results

### Backend Test Suite (Maven / JUnit 5 / Mockito / SpringBootTest)
```bash
cd backend
mvn test "-Dspring.profiles.active=test"
```
**Observed Result:** `Tests run: 18, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`)
- `AuthenticationTest` (5 tests): BCrypt hashing/verification, JWT signing & claim parsing, tampered token rejection, fail-fast on missing `JWT_SECRET` in `prod`, fail-fast on short/weak secrets.
- `AssignmentEngineTest` (3 tests): lowest active workload selection, deterministic user-ID tie-breaking, empty candidate handling.
- `SlaServiceTest` (2 tests): DB policy due-date calculation and priority fallback defaults.
- `TicketStatusTransitionTest` (4 tests): valid status transitions, resolution timestamp/notes tracking, invalid transition rejection, customer restriction enforcement.
- `ResolveXIntegrationTest` (4 tests): unauthenticated `401` checks, public registration forced-`CUSTOMER` enforcement, Admin-only staff creation, full 10-step E2E workflow (register → create ticket → IDOR checks → manager assign → employee progress/comment/attachment upload & download → customer reopen → SLA overdue breach escalation → role dashboards → KB draft isolation → audit logs).

### Frontend Checks (Lint, TypeScript & Production Build)
```bash
cd frontend
npm run lint
npm run build
```
**Observed Result:** `oxlint`: `0` errors (`10` non-blocking warnings); `tsc -b && vite build`: succeeded cleanly (`dist/` bundle generated).

---

## 15. Screenshots

*Screenshots are not yet attached. Recommended views to capture from the live application (`http://localhost:5173`):*
- `[Placeholder: Login & Quick Demo Role Selector]`
- `[Placeholder: Executive Admin Dashboard (KPIs & Recharts Telemetry)]`
- `[Placeholder: Ticket Detail View (Comments, Attachments, Audit Timeline)]`
- `[Placeholder: SLA Policies & Active Breach Escalations]`

---

## 16. Future Improvements

- SMTP email integration for password recovery and external SLA breach notifications.
- Scheduled automated integration test execution against a containerized PostgreSQL instance (Testcontainers) in CI.
- Frontend unit/component test coverage using Vitest + React Testing Library and dynamic route code-splitting to reduce main JS chunk size.
- Full CRUD administrative UI for Departments and Ticket Categories.

---

## 17. License

This project is licensed under the **Apache License 2.0** — see the [`LICENSE`](./LICENSE) file for details.
