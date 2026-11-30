# Application Tracker — Design

**Date:** 2026-11-30
**Status:** approved by Parker on 2026-11-30
**Companion:** [README.md](../../../README.md) holds the product description, schema, API list, and feature details. This doc records *why* and *what was decided*, and points to the README for the details instead of repeating them.

---

## 1. Intent

Parker is job hunting now and wants a backend project on their resume **as soon as possible** that they also **use every day** during the search. The project has to:

1. **Demonstrate Java/backend skills** recruiters look for: Spring Boot, PostgreSQL, REST, security, scheduled jobs, analytics SQL, Docker, real integration tests, CI, deployment.
2. **Actually be useful**, so it gets real usage and produces real numbers for the resume ("tracked 80+ applications, 70% of status changes automated").
3. **Automate the boring parts** (status updates from emails, ghost detection, reminders) so tracking is mostly hands-off.

Quality is more important than speed. Parker explicitly asked for good work over fast work.

## 2. Goals, non-goals, anti-goals

**Goals**
- A live, public URL and a public GitHub repo (`PLemery/application-tracker`) after Milestone 1.
- Parker tracks real applications on the live site from Milestone 1 onward.
- Every status change is recorded in an append-only history with who/what made it.
- Automation (Milestones 2–3) moves most applications through their stages without manual input, and never silently makes a low-confidence change.
- Code a hiring manager would be happy to read: clear layering, tests against real Postgres, consistent style, sensible commits.

**Non-goals (for this build)**
- Multi-tenant SaaS features (billing, teams, admin panel). The app is multi-user *safe* (strict per-user isolation) but built for one real user plus a demo account.
- A React/SPA front end. **Noted for later (Parker):** a richer UI (likely React + TypeScript) may be added as a future milestone, especially if Parker targets full-stack roles. Keep the REST API complete and UI-independent so that a new front end needs no backend changes.
- Mobile app, browser extension, LLM features, resume file uploads (all Milestone 4 / stretch, out of scope for this run).
- Scraping LinkedIn or Indeed.

**Anti-goals (would count as failure even if it "works")**
- A user can see or change another user's data.
- Automation silently changes a status wrongly with no trace or no way to undo it.
- The same reminder or email gets processed twice.
- The hosted app can be used to make requests to internal addresses (SSRF), or to send email on behalf of strangers.
- Secrets (app password, JWT key, DB password) committed to git.
- Mocked-database tests that pass while real SQL is broken.

## 3. Constraints

- **Machine:** macOS, Java 27 installed (build targets Java 25 via Gradle toolchain), Docker via OrbStack (working), no system Maven/Gradle (use the Gradle wrapper), `gh` logged in as `PLemery`.
- **Framework:** Spring Boot 4 (Parker confirmed). Generate the project from start.spring.io with the latest 4.x and pin versions from there.
- **Everything free (Parker).** No paid hosting, and nothing running on Parker's computer to keep it alive.
  - **App:** Render **free** web service, deployed as a Docker image (Render has no native Java runtime). It sleeps after 15 idle minutes, and the first request after that takes ~30–60 s. Free instances have **512 MB RAM**, so the JVM must be tuned to fit (heap limits, lazy init where sensible) and startup kept fast.
  - **Database:** **Neon** free Postgres. Not Render's free Postgres, which is deleted after 30 days. Neon's free tier doesn't expire; it also scales to zero, so the first query after idle is slightly slower.
  - **Timer:** **GitHub Actions scheduled workflows** (free for public repos) call the app's job-trigger endpoint. This replaces relying on in-app timers, which can't fire while the app is asleep. GitHub's schedule can run minutes late, and scheduled workflows are disabled after 60 days without repo activity.
- **Email:** Gmail with an app password, for both IMAP (reading the `job-apps` label) and SMTP (sending reminders). Not the Gmail API: its restricted scope means weekly re-login for an app in Google's Testing mode.
- **Secrets:** environment variables only. Locally, a git-ignored `.env` file imported by Spring; in production, Render's environment settings. Parker enters the values; they are never pasted into chat.
- **Human dependencies:** Parker already has a Render account; the Render plugin must be signed in (`/mcp`) before the M1 deploy. Parker creates a free Neon account before the M1 deploy. Parker also creates the Gmail app password, label, and filter (start of M2). Everything else is done by the agents.

## 4. Approaches considered

| | Approach | Trade-off |
|---|---|---|
| **A (chosen)** | **Usable first, then automate.** M1 = core tracking + simple server-rendered UI + deploy; then email ingestion; then URL import + scheduler. | Fastest path to a live, usable app with no loss in final quality. Real usage informs the automation design. Requires two auth styles (session + JWT). |
| B | Same order, React front end | More full-stack credibility, but roughly doubles UI work, adds a second codebase, delays the first live version a lot. |
| C | README's original order: all backend first, UI last | Cleanest story on paper, but no usable app or live link until the end (~2–3 weeks), and automation gets designed from guesses instead of real use. |

Parker picked **A** after asking whether C would give a better final product. It wouldn't: same features, same reviews, and A gets real-usage feedback before automation is built.

## 5. Decisions

Marked **(Parker)** when Parker decided it, **(Claude)** when it's my call that Parker can override.

### Stack and structure
- **Java 25 + Spring Boot 4 + Gradle wrapper (Kotlin DSL)** — Boot 4 (Parker), the rest (Claude).
- **Single Spring Boot app, single Gradle module**, packaged by feature, not by layer (Claude). For example: `auth`, `application`, `company`, `resume`, `interview`, `contact`, `stats`, `ingest` (M2), `mail` (M2–M3), `importer` (M3), `scheduler` (M3), `web` (shared UI bits), `common`. Inside each feature: controller(s), service, repository, entities, DTOs.
- **Data access:** Spring Data JPA for CRUD; `JdbcClient` with hand-written SQL for analytics (funnel, conversion, response time, weekly), because those queries use `FILTER`, window functions, and `date_trunc` and read better as SQL (Claude).
- **Migrations:** Flyway, one migration per schema change, never edited after merge (Claude).
- **Schema:** as in the README "Database schema" section, including `changed_by` on `status_history`, `found_via`, salary currency/period, `notes`, `last_status_change_at`, the uniqueness constraints, and `users.timezone`. M1 creates every table except `reminders` and `inbound_emails` (added in their milestones).

### Front end
- **Thymeleaf + htmx, served by the same app** (Claude, accepted with approach A).
- **Pages in M1:** login/register, applications list (filter by status, search, sort), application detail (fields, allowed-transition buttons, history timeline, interviews, contacts, notes), add/edit form, dashboard (funnel, callback rate per resume, response time, weekly chart), resumes list.
- **Styling:** Pico.css plus a small custom stylesheet, no build step (Claude). It must look clean and professional because it's on a resume, but not elaborate.
- **Charts:** Chart.js for the dashboard (funnel, weekly applications). The page embeds the numbers as JSON, and Chart.js draws them (Claude).
- **No CDNs:** htmx, Pico.css and Chart.js files are committed under `static/` (or pulled in as WebJars), so the app has no runtime dependency on outside servers (Claude).
- **Design pass:** before the M1 deploy, run a UI review and polish pass with the `impeccable` skill (Claude).

### Auth and security
- **Two security filter chains** (Claude): session + form login + CSRF for web pages; stateless JWT bearer auth for `/api/v1/**`.
- **JWT via Spring Security's OAuth2 Resource Server** support with an HMAC key from an environment variable, rather than a third-party JWT library (Claude). Short-lived access tokens; no refresh tokens in this build.
- **Password hashing** with Spring's `DelegatingPasswordEncoder` default (Claude).
- **Per-user isolation:** every repository query is scoped by the authenticated user's id; a request for another user's resource returns **404** (not 403, which would reveal that it exists). Integration tests prove it for every resource type (Claude).
- **Registration** is open locally and **controlled by a config flag in production, off by default** (Claude). Parker's account is created via the flag or a one-time setup step.
- **Demo account** for recruiters on the live site, with seeded realistic fake data and the login shown on the login page. Reset nightly; all outbound email and IMAP features disabled for it (Claude).

### Status model
- **State machine** exactly as the README transition table; the service layer is the only place status changes. `PUT` can't change status; `PATCH /status` is the only API path (README).
- **Invalid move:** `409 Conflict` from the API, an error message in the UI. **Same-status move from automation** (e.g. a confirmation email for an already APPLIED app): no-op, not an error (README).
- Status change + history insert in one `@Transactional` service method.

### Corrections and undo (Claude)
- The transition table governs *normal* progress. Mistakes are fixed through two separate operations that bypass it:
  - **Undo last change:** reverts the most recent history row for an application, whoever made it (Parker, email, scheduler). Shown as an "Undo" link on the latest timeline entry and in the confirmation message after any automated change.
  - **Correct status:** Parker can set any status directly (UI: "Fix status…"; API: `PATCH /status` with `"correction": true`). Recorded as a history row with `changed_by = MANUAL` and `is_correction = true`.
- `status_history` gains `reverted_by_id` (nullable FK to the row that undid it) and `is_correction` (boolean). Rows are still never edited or deleted, apart from setting `reverted_by_id` once.
- **Stats ignore reverted rows and the undo rows themselves.** Correction rows count as the real status from that point on.

### Timestamps and backdating (Claude)
- `status_history` has **`occurred_at`** (when it really happened: the date Parker enters, or the email's `Date` header) and **`recorded_at`** (when the row was written). All stats use `occurred_at`.
- **Creating an application writes a history row** (`old_status = NULL`). `POST /applications` and the add form accept a **starting status** (default SAVED) and an **"applied on" date**, so applications sent before the app existed can be entered accurately. Status changes in the UI and API accept an optional `occurred_at` (default now, can't be in the future).
- `applications.applied_at` and `last_status_change_at` are derived from history `occurred_at`, kept in sync by the service.

### Email ownership (Claude)
- **Single owner, set by config.** IMAP credentials, the SMTP sender, and `app.owner-email` live in environment variables. Ingested emails attach only to the owner's account. Outbound mail (reminders, digests, prep emails) is sent **only to the owner's address**, so the app can never email arbitrary registered users. The demo account and any other users get no email features.
- Per-user mail accounts (encrypted credentials in the database) are a Milestone 4 stretch idea, out of scope.

### Deleting (Claude)
- **Hard delete** of an application cascades to its `status_history`, `interviews` and `reminders`. Linked `inbound_emails` keep their row with `application_id` set to NULL, so the email isn't processed again. Deleted applications drop out of stats. That's intended, since delete means "added by mistake"; giving up on an application is WITHDRAWN. The UI asks for confirmation. `UNIQUE (user_id, job_url)` needs no special handling.

### Stats
- Definitions as in the README "Stat definitions" section. Computed from `status_history.occurred_at` with SQL, not in Java, excluding reverted and undo rows.

### Testing
- **TDD** for services and endpoints (superpowers process).
- **Testcontainers Postgres** for every repository/integration test, one shared container per test run for speed. No H2, no mocked repositories for persistence logic.
- **MockMvc** for API and page controllers, including security (unauthenticated, wrong user, CSRF).
- **WireMock** for job board APIs (M3), **GreenMail** for SMTP/IMAP (M2–M3).
- **CI:** GitHub Actions runs the full test suite on every push and PR to `main`.

### Deployment
- **Multi-stage Dockerfile** (build with the wrapper, run on a slim JRE image), Docker Compose for local Postgres (Claude).
- **Render free web service** from the Dockerfile, deploys from `main`, `DATABASE_URL` points at **Neon**, Flyway migrates at startup, `/actuator/health` as the health check (Claude). Infrastructure described in a `render.yaml` Blueprint so it's reproducible (Claude).
- **Wake-up notice:** the login page and README say the free host may take up to a minute to wake (Claude).
- **Swagger UI** at `/swagger-ui` on the live site.

### Background jobs: triggered, catch-up, idempotent (Claude, follows from "everything free")
- Jobs don't rely on in-app timers in production. Each job is a service method exposed through **`POST /internal/jobs/{job}`**, protected by a secret token header (env var) and excluded from the user-facing security chains. A GitHub Actions workflow calls it on a schedule. A small retry handles cold starts. Locally, an optional `@Scheduled` profile calls the same methods.
- **Every job catches up.** It processes everything that became due since the last successful run (unread emails, reminders with `remind_at <= now` and not yet sent, applications past the ghost threshold), not only "today's" items. Late, missed, or doubled runs are safe.
- **Every job is idempotent.** Unique keys (`message_id`, reminder rows) and conditional updates make a second run a no-op. A `job_runs` table records each run (job, started/finished, items processed, error), for debugging and for "since last run" queries.
- **Schedule:** email check every ~30 min (M2); daily jobs (reminders, auto-ghost, liveness, digest, demo reset) once a day at a fixed UTC time; per-user timezone decides *which day* something is due, not when the job runs.
- **M1 ships the mechanism** (endpoint, token, `job_runs`, workflow) with one job: the nightly demo reset.

### Automation details (M2–M3)
- As written in the README "Feature: automation" section: the URL import strategy design and SSRF rules, the scheduler job table, the email ingestion pipeline (IMAP, dedupe by `Message-ID`, matcher, rule classifier, confidence threshold 0.9, `/inbox` review queue), confirmation-email handling, and backfill. All of them run as triggered jobs (above).
- Backfill can take longer than one request should, so it runs in batches across several triggered runs, resuming from where the last batch stopped.

## 6. Milestones and check-ins

| Milestone | Scope | Exit criteria | Check-in |
|---|---|---|---|
| **M1: Usable + live** | Everything in §5 except automation | Parker can register/log in on the live URL, add and move applications (including backdated ones), see history and dashboard; demo account works; CI green; repo README shows the live link | **#2** after deploy: Parker uses it for a few days, then gives feedback |
| **M2: Email ingestion + backfill** | IMAP reader, matcher, rule classifier, confirmation-email handling (create or advance), backfill of past months, inbox review UI | Backfill over Parker's real `job-apps` label recreates past applications with correct dates; new emails produce correct updates or inbox items | **#3** after the first real backfill, to tune rules |
| **M3: Smart input + scheduler** | URL import, filling in job details for email-created applications from job board APIs, outbound email, all scheduler jobs | Pasting a Greenhouse/Lever/Ashby link fills the form; reminders and auto-ghost work on the live site | none |

**Why email comes before URL import (Claude, after Parker's answer):** Parker's past applications exist only in their email, with no spreadsheet. Backfill is the only way to get that history in, and the dashboard isn't meaningful without it. URL import only helps with *new* applications, so it waits. No CSV import is needed.

**Backfill and manual entries:** applications Parker types in during M1 will also show up in backfilled email. The matcher treats them like any other match: same status means no-op, a later status advances it, ambiguous matches go to the inbox. No duplicates are created.

Check-in **#1** is approving this document. Outside check-ins, the main agent stops only for things only Parker can do (Render plugin sign-in, Neon account, Gmail app password, entering secrets, permission prompts), batched into one request.

Each milestone gets its **own implementation plan** (superpowers `writing-plans`), written just before that milestone starts, so later plans can use what was learned from earlier ones.

## 7. How the work is run

- **Main agent orchestrates** using superpowers `subagent-driven-development`: one fresh implementer subagent per plan task, followed by a spec-compliance review and a code-quality review, each by a separate subagent; fixes are made before the next task starts.
- **Subagents run on Opus at medium effort** (Parker: bigger model, lower effort).
- **End of each milestone:** a whole-milestone code review and a security review before deploy.
- **Git:** work on a branch per milestone, PR into `main`, CI must pass, the main agent merges after reviews (no human merge gate per Parker's "just run it" decision, except where a check-in falls).

## 8. Left to the builder

- Exact library versions (take latest stable compatible with Boot 4).
- Package and class names within the feature layout.
- DTO shapes and validation messages.
- Page layout details and copy, within "clean and professional".
- Demo seed data contents (realistic but fictional companies and people).
- Index choices beyond those needed by the search and stats queries.
