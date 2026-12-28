# Application Tracker

A Spring Boot + PostgreSQL web app for tracking job applications. You paste a job URL and the app fills in the details. After that, it does most of the tracking itself: it reads your job-related emails to update statuses, marks applications as ghosted when they go quiet, notices when postings close, and sends follow-up reminders. A dashboard shows how your search is going.

> **Status:** Milestone 1 is live at **[application-tracker-21b4.onrender.com](https://application-tracker-21b4.onrender.com)**. Use the "Sign in to the demo" button to try it. Milestones 1 and 2 are done: the app reads my real job inbox every 2 hours and has tracked 85 of my applications from 216 emails, with two thirds of all status changes made by email rather than by hand. Next: M3 (URL import and the scheduler).
> **Goal:** a resume-quality backend project I'll actually use during my own job search.

![Dashboard of the live demo: funnel, weekly activity, resume performance and upcoming interviews](docs/images/dashboard.png)

---

## Why build this

- **Resume:** shows Spring Boot, PostgreSQL, REST APIs, security, scheduled jobs, email processing, and analytics SQL, which are the skills Java and backend roles look for.
- **Real use:** I need to track applications anyway, so it gets real use instead of being a throwaway demo.
- **Interview story:** "I built this for my own job search, then automated the boring parts" leads naturally into the design decisions below.

---

## How it works (one application, start to finish)

1. **Find a job.** Click **Add Application** and paste the job URL. The app pre-fills the company, title, location, and salary. I fix anything wrong, pick which resume I'm sending, and save it as **Saved**.
2. **Apply.** I submit the application on the company's site. The "Thanks for applying" email arrives, and the app moves the application to **Applied** on its own, dated when the email was sent. If I applied without saving it first (e.g. LinkedIn Easy Apply), the app creates the application from the email.
3. **No response.** Every morning a scheduled job checks for stale applications and emails me: *"You applied to Stripe 14 days ago. Consider following up."* After 30 days of silence, or sooner if the posting has closed, it marks the application **Ghosted**.
4. **Progress.** An OA invite or interview email moves it to **OA** or **Interview**. I add the interview date, interviewer, prep notes, and recruiter contact. The night before, I get a prep email with the saved job description and my notes.
5. **Outcome.** A rejection or offer email marks it **Rejected** or **Offer**. Every change is stored in history, along with who made it: me, an email, or the scheduler.
6. **Review queue.** When the app isn't sure about an email (low confidence or an unknown company), it doesn't guess. The email goes into a queue for me to approve with one click.
7. **Dashboard.** Shows the funnel (60 applied → 12 OAs → 5 interviews → 1 offer), callback rate per resume version, average reply time, and how many applications are still waiting. A weekly digest email sends the same numbers.

### Stages and allowed transitions

`SAVED → APPLIED → OA → INTERVIEW → OFFER`, and from most stages an application can also end as `REJECTED`, `GHOSTED`, or `WITHDRAWN`.

| From | Can move to |
|---|---|
| SAVED | APPLIED, WITHDRAWN |
| APPLIED | OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN |
| OA | INTERVIEW, REJECTED, GHOSTED, WITHDRAWN |
| INTERVIEW | OFFER, REJECTED, GHOSTED, WITHDRAWN |
| GHOSTED | OA, INTERVIEW, OFFER, REJECTED (a late reply brings it back) |
| OFFER | WITHDRAWN (declined) |
| REJECTED, WITHDRAWN | — (final) |

The service layer enforces this as a state machine. Any request for a move not in the table gets `409 Conflict`. Automated changes follow the same rules as manual ones. To fix a mistake, you add a new history row; you never edit the old one.

---

## Architecture

```
  Browser (web UI)      API clients (Swagger, extension)      Gmail (label "job-apps")
     │ session login        │ JWT                                │ IMAP poll
     ▼                      ▼                                    ▼
  Spring Boot app
   ├── Web pages     → Thymeleaf + htmx (/applications, /dashboard, /inbox)
   ├── REST API      → JSON under /api/v1 (/applications, /stats, /import, /inbox)
   ├── Services      → business rules (state machine; status change also writes history)
   ├── Repositories  → SQL to Postgres
   ├── Importers     → fill in job details from a URL
   ├── Email ingest  → match email to application, classify, apply or queue for review
   └── Jobs          → reminders, auto-ghost, posting liveness, digest, email check (triggered by GitHub Actions on a schedule)
        │
        ▼
  PostgreSQL
```

### Tech stack
| Area | Choice |
|---|---|
| Language / framework | Java 25 (LTS), Spring Boot 4, Gradle (wrapper included) |
| Database | PostgreSQL (Docker locally, Neon free tier in production) |
| Data access | Spring Data JPA for CRUD, plain SQL (`JdbcClient`) for analytics queries |
| Migrations | Flyway |
| Auth | Spring Security: session login for the web UI, JWT for the REST API (two security filter chains) |
| Front end | Thymeleaf + htmx, served by the same Spring app |
| HTML parsing | Jsoup |
| Email in | Jakarta Mail (IMAP) |
| Email out | Spring Mail (SMTP) |
| Testing | JUnit 5, MockMvc, Testcontainers (real Postgres in tests), GreenMail (fake mail server), WireMock (fake job board APIs) |
| Docs | springdoc-openapi (Swagger UI) |
| DevOps | Docker (OrbStack locally), Docker Compose, GitHub Actions (CI + scheduled job triggers), Render free web service |

---

## Run locally

**Prerequisites:** Docker (OrbStack works). You don't need to install Java: the Gradle toolchain downloads JDK 25 on the first build.

```bash
./gradlew bootRun   # starts Postgres 17 automatically via compose.yaml, then the app
```

Open http://localhost:8080.

```bash
./gradlew test      # runs the tests against a throwaway Postgres 17 (Testcontainers)
```

To override the dev defaults locally, put `APP_*` settings (`APP_JWT_SECRET`, `APP_JOBS_TOKEN`, `APP_REGISTRATION_ENABLED`, `APP_DEMO_ENABLED`, `APP_DEMO_PASSWORD`) in a git-ignored `.env` file: copy `.env.example` and uncomment only the lines you need (a blank value overrides the dev default). Locally the database comes from `compose.yaml`, so the `SPRING_DATASOURCE_*` names in `.env.example` are only needed as real environment variables in production.

---

## Live demo

**[application-tracker-21b4.onrender.com](https://application-tracker-21b4.onrender.com)**. Click **Sign in to the demo**, or sign in as `demo@example.com` / `demo-tracker-2026`. The API docs are at [`/swagger-ui.html`](https://application-tracker-21b4.onrender.com/swagger-ui.html).

- It runs on Render's free web service with Neon Postgres. The free tier sleeps when idle, so the first load can take up to a minute.
- The demo account is shared and resets every 6 hours, when a GitHub Actions cron calls `/internal/jobs/demo-reset`. The reset also seeds a small, fictional `/inbox`: two emails waiting for review, one applied automatically and one ignored job alert. The demo account never reads real mail.
- Deployment steps and the smoke test are in [`docs/deploy.md`](docs/deploy.md).

---

## Database schema

The current tables, matching the Flyway migrations (`V1__core_schema.sql` to `V6__inbound_email_reopened_at.sql`). `reminders` arrives in a later milestone.

```
users            (id, email, password_hash, timezone,
                  is_demo, created_at)                   -- is_demo: the public demo account
                 UNIQUE (lower(email))                   -- case-insensitive

companies        (id, user_id, name, domain, website, created_at)
                 UNIQUE (user_id, lower(name))           -- "Stripe" and " stripe " are one company

contacts         (id, company_id, name, email, role, linkedin_url, created_at)

resumes          (id, user_id, label, file_url, created_at)
                 UNIQUE (user_id, lower(label))

applications     (id, user_id, company_id, resume_id, title, job_url,
                  location, found_via,                   -- LINKEDIN, INDEED, COMPANY_SITE, REFERRAL,
                                                         -- RECRUITER, JOB_BOARD, OTHER
                  status, salary_min, salary_max,
                  salary_currency, salary_period,        -- USD / YEAR, HOUR
                  notes, description_snapshot,
                  posting_closed_at,                     -- set by the liveness check
                  applied_at, last_status_change_at,
                  created_at, updated_at,
                  version,                               -- optimistic locking
                  search_vector)                         -- generated tsvector for full-text search
                 UNIQUE (user_id, job_url)
                 FK (company_id, user_id), FK (resume_id, user_id)   -- can't link another user's rows

status_history   (id, application_id, old_status, new_status,
                  occurred_at,                           -- when it really happened (stats use this)
                  recorded_at,                           -- when the row was written
                  changed_by,                            -- MANUAL | EMAIL | SCHEDULER | EXTENSION
                  is_correction, is_undo,                -- fixes and undo, without editing old rows;
                  reverted_by_id,                        -- an undo row is marked is_undo
                  inbound_email_id)                      -- which email caused it (FK added in M2)

interviews       (id, application_id, scheduled_at,
                  type, notes, created_at)               -- PHONE_SCREEN | TECHNICAL | BEHAVIORAL |
                                                         -- ONSITE | FINAL | OTHER

job_runs         (id, job_name, started_at, finished_at,
                  status, items_processed, error)        -- RUNNING | SUCCEEDED | FAILED
                 UNIQUE (job_name) WHERE status = 'RUNNING'   -- one run of a job at a time

inbound_emails   (id, user_id, message_id, from_address, from_name, subject,
                  received_at,                           -- the email's Date header (never after the fetch)
                  body_text, is_bulk,                    -- text only, capped at 20,000 chars; bulk = list headers
                  state,                                 -- RECEIVED | AUTO_APPLIED | LINKED | IGNORED |
                                                         -- PENDING_REVIEW | ACCEPTED | DISMISSED
                  detected_status, confidence, rule,     -- what the classifier read, and which rule decided
                  extracted_company, extracted_title,
                  application_id, candidate_ids,         -- the linked application, or the possible matches
                  note,                                  -- outcome or reason for review, shown in /inbox
                  fetched_at, processed_at,
                  reopened_at,                           -- set when I send a handled email back to review
                  version)
                 UNIQUE (user_id, message_id)            -- the same email is never processed twice
                 FK (application_id, user_id)            -- ON DELETE SET NULL: deleting an application keeps its emails

mail_sync_state  (source_key, uid_validity, last_uid,    -- source_key = "<username>:<folder>": how far
                  updated_at)                            -- the IMAP folder has been read

sender_rules     (id, user_id, from_address, from_name,  -- address lowercased, '' when no display name
                  action, created_at)                    -- IGNORE | TRUST
                 UNIQUE (user_id, from_address, from_name)
```

Planned for a later milestone:

```
reminders        (id, application_id, kind, remind_at, sent_at)
                 UNIQUE (application_id, kind, remind_at)   -- can't send the same reminder twice
```

**Main design decision:** store history, not just current state. If only `status = REJECTED` were stored, stats like "average days to reply" or "OA → interview conversion" would be impossible. `status_history` is an append-only log, and all the analytics come from it. The `changed_by` column shows whether I made a change or an automation did. That makes automated changes easy to check and to undo.

### Stat definitions
- **Callback rate** (per resume) = applications that reached OA or later ÷ applications that reached APPLIED.
- **Reply time** = days from APPLIED to the first later change that wasn't made by the scheduler (so an auto-GHOSTED doesn't count as a reply).
- **Stale** = time since `last_status_change_at`, not `updated_at`. Editing notes shouldn't reset the follow-up timer.

---

## API (draft)

All routes below live under `/api/v1` and use JWT. The web pages call the same service layer directly.

```
POST   /auth/register
POST   /auth/login                        → returns JWT

POST   /applications/import   {url}       → returns pre-filled fields (does NOT save)
GET    /applications?status=INTERVIEW&q=google
POST   /applications
GET    /applications/{id}
PUT    /applications/{id}                 → edits fields; status is NOT accepted here
PATCH  /applications/{id}/status          → the only way to change status; writes status_history
GET    /applications/{id}/history
DELETE /applications/{id}

GET    /companies                          (created automatically by name on import/save)
PUT    /companies/{id}
POST   /companies/{id}/contacts

POST   /applications/{id}/interviews
PUT    /interviews/{id}
DELETE /interviews/{id}

POST   /resumes                            (file upload)
GET    /resumes

GET    /inbox?tab=review|handled           → emails waiting for review, or already handled
GET    /inbox/{id}
POST   /inbox/{id}/accept                  → link to an application (optionally moving its status) or create one;
                                             "trustSender": true also trusts the sender
POST   /inbox/{id}/dismiss?ignoreSender=true
POST   /inbox/{id}/reopen                  → send a linked, ignored or dismissed email back to review
GET    /inbox/sender-rules
DELETE /inbox/sender-rules/{id}

GET    /stats/funnel                       → count per stage
GET    /stats/resume-performance           → callback rate per resume
GET    /stats/response-time                → avg days to first reply
GET    /stats/weekly                       → applications and replies per week (date_trunc)
```

---

## Feature: autofill from a job URL

Paste a link, and the backend fetches the page and pulls out the details. The form opens **pre-filled but editable**.

### Ways to extract details, tried in order
1. **Job board APIs** (most reliable). Greenhouse, Lever, and Ashby have free public job board APIs. Detect the domain and call the API instead of scraping.
   ```
   boards.greenhouse.io/stripe/jobs/12345        (also job-boards.greenhouse.io)
     → GET boards-api.greenhouse.io/v1/boards/stripe/jobs/12345
   jobs.lever.co/acme/<id>
     → GET api.lever.co/v0/postings/acme/<id>
   jobs.ashbyhq.com/acme/<id>
     → GET api.ashbyhq.com/posting-api/job-board/acme   (find the job by id)
   ```
   Many company career pages are Greenhouse underneath and carry a `?gh_jid=12345` parameter. Detect that too.
2. **JSON-LD `JobPosting`.** Many job pages include structured data for Google Jobs in a `<script type="application/ld+json">` tag. Parse it with Jsoup to get the title, company, location, and sometimes salary.
3. **Meta tags.** `<title>`, `og:title`, and `og:site_name` as a fallback.
4. **Manual.** Leave the rest blank for me to fill in.

### Where it won't work well
| Site | Problem | Workaround |
|---|---|---|
| LinkedIn / Indeed | Login required, blocks bots, terms forbid scraping | Browser extension (the page is already open in my browser, so the server never scrapes) or paste the job text |
| Workday | Page is built by JavaScript, so the raw HTML is empty | Browser extension or paste the job text |
| Small company sites | No standard format | Meta tags + manual entry, optional LLM extraction |

### Code structure (strategy pattern)
There are two kinds of importers. API importers work from the URL. HTML extractors work on a page that has already been fetched, so it's fetched only **once**, and their partial results are merged.

```java
public interface JobBoardApi {                 // Greenhouse, Lever, Ashby
    boolean supports(URI url);
    Optional<JobDetails> fetch(URI url);
}

public interface HtmlExtractor {               // JSON-LD, meta tags
    JobDetails extract(Document page);         // may fill only some fields
}

@Component @Order(1) class GreenhouseApi  implements JobBoardApi   { ... }
@Component @Order(2) class LeverApi       implements JobBoardApi   { ... }
@Component @Order(3) class AshbyApi       implements JobBoardApi   { ... }
@Component @Order(1) class JsonLdExtractor  implements HtmlExtractor { ... }
@Component @Order(2) class MetaTagExtractor implements HtmlExtractor { ... }

@Service
public class JobImportService {
    private final List<JobBoardApi> apis;          // Spring injects them sorted by @Order
    private final List<HtmlExtractor> extractors;
    private final SafeHttpClient http;             // all SSRF checks live here

    public JobDetails importFrom(String url) {
        URI uri = http.validate(url);

        for (JobBoardApi api : apis) {
            if (api.supports(uri)) {
                Optional<JobDetails> details = safeFetch(api, uri);
                if (details.isPresent()) return details.get();
            }
        }

        Document page = http.fetchHtml(uri);       // fetched once
        return extractors.stream()
            .map(e -> safeExtract(e, page))
            .reduce(JobDetails.empty(url), JobDetails::fillMissingFrom);
    }
}
```
Supporting a new site means adding **one class**. Spring finds it automatically. `@Order` matters here: Spring doesn't guarantee list order without it, and a catch-all extractor running first would hide the better ones.

### Safety requirements
- **SSRF protection** (all in `SafeHttpClient`):
  - Allow only `http`/`https`.
  - Resolve DNS and check the **resolved IP**, not the hostname string (otherwise `evil.com` can point at `10.0.0.1`).
  - Block loopback (`127.0.0.0/8`, `::1`), private ranges (`10.x`, `172.16–31.x`, `192.168.x`, `fc00::/7`), link-local (`169.254.x.x`, `fe80::/10`), and `0.0.0.0`.
  - Turn off automatic redirects and check **every redirect hop** again.
- Timeouts (around 5 seconds) and a maximum response size.
- Cache parsed results per URL.
- Save a **copy of the job description** (`description_snapshot`), because postings often disappear after they close, and the copy is useful for interview prep.

---

## Feature: automation

The goal is that after I click **Save**, I almost never have to change a status by hand.

### 1. Email ingestion (the main feature)

Most status changes come with an email: "Thanks for applying", "Complete this assessment", "Let's schedule a call", "Unfortunately…". The app reads those emails and updates the status.

```
Gmail filter (ATS senders, "application", "interview", ...) → label "job-apps"
        │  email-check job every 2 h (GitHub Actions), IMAP, read-only, only that label
        ▼
Phase 1, fetch: read the next batch of the label in UID order and store each message once
                (UNIQUE (user_id, message_id)) as RECEIVED, with the folder position in mail_sync_state
Phase 2, process (only once the label has been read to the end, so a backfill is applied in date order):
  each RECEIVED email, oldest first, in one transaction with its effects
  1. Classify → APPLIED | OA | INTERVIEW | OFFER | REJECTED | IGNORE | UNKNOWN, with a confidence
       RuleClassifier: regex on known phrases, plus a rejection safety net (below)
  2. Extract company and title; match against my applications (company, then title)
  3. Decide:
       sent by me (my own reply in a labelled thread)     → IGNORED ("Sent by you")
       sender I chose to ignore, nothing to act on,
         and no rejection wording                         → IGNORED
       IGNORE at ≥ 0.9                                    → IGNORED
       UNKNOWN, or below 0.9                              → PENDING_REVIEW in /inbox
       matched, already in that status                    → LINKED (no history row)
       matched, a confirmation after the app moved on     → LINKED
       matched, email older than the app's latest change:
         a confirmation                                   → LINKED
         any other status (OA, interview, rejection, …)   → PENDING_REVIEW, linked
       matched, transition not allowed                    → PENDING_REVIEW
       matched, transition allowed                        → AUTO_APPLIED (changed_by = EMAIL, dated by the email)
       several applications match                        → the one whose title matches exactly,
                                                            else PENDING_REVIEW with the candidates
       no match, confident confirmation about a job       → AUTO_APPLIED: creates the application
                                                            (titled "Role not stated in email" when the
                                                            email names no job; a later email fills it in)
       no match, confident OA or interview invite
         that names the company and the job               → AUTO_APPLIED: creates it at that status
       no match, nothing job-related in it                → IGNORED ("Not about a job")
       no match otherwise                                 → PENDING_REVIEW
```

**Rejection safety net:** if an email holds any rejection wording ("unfortunately", "regret", "other candidates", …) and the winning rule says anything but REJECTED (APPLIED, OA, INTERVIEW, OFFER or IGNORE), its confidence is capped at 0.85, so it goes to `/inbox` instead of being filed as a confirmation or a step ("we will not schedule an interview") or dropped. A confirmation whose fine print uses that wording costs one click; a rejection is never silently lost. Conditional boilerplate is the one exception, because on my real inbox it was always a confirmation: "if you are not selected…", "candidates not selected will be notified", "unable to provide feedback to everyone who applies". Only that clause is skipped, so a real rejection sentence next to it still holds the email.

**Tuned on a real inbox:** the first backfill (Sept–Dec, about 170 emails) left 111 for review. Two tuning rounds, each test-first with anonymized fixtures built from the real emails and an adversarial review, brought that to 1. Most of the gain came from three changes: company-only confirmations create an application with a placeholder title, ATS footers and "Join our Talent Community" no longer outvote real wording, and an email with nothing job-related in it is ignored instead of queued.

**Learning from clicks:** when I dismiss an email I can tick "Always ignore emails from …", and when I accept one, "Trust … as a job sender". A rule matches the sender's address and display name together (a shared ATS address sends for every company). Ignore only applies to emails the pipeline couldn't act on anyway, never to a confident status, a detected rejection, or any email with rejection wording (the safety net's check, even when no rule could read the email); trust counts as a strong job signal and never lowers the 0.9 threshold.

#### The application confirmation email

This is the most common email, and usually the easiest to read. There are three cases:

| Situation | What happens |
|---|---|
| I saved the job first (pasted the URL) | The email matches the SAVED application → move to APPLIED. Easy match, because the company and title are already stored. |
| I applied directly and never saved it (LinkedIn Easy Apply, a careers page) | No match → **create** the application in APPLIED with the company and title pulled from the email. Then try to fill in the rest: if the company has a Greenhouse/Lever/Ashby board, search its job list for that title to get the `job_url`, location, and description snapshot. If the company or title can't be extracted confidently, it goes to `/inbox` instead. |
| I already marked it APPLIED by hand | No-op. Link the email to the application and don't add a duplicate history row. |

Details that matter:
- **`applied_at` comes from the email's `Date` header**, not from when the poller happened to read it.
- **Same company, several roles:** match on title too. If it's still ambiguous, send the email to `/inbox` instead of guessing.
- **Structured senders are easy:** LinkedIn Easy Apply, Workday, Greenhouse, and Lever confirmations follow fixed templates, so regex rules handle them reliably without an LLM.
- **Not every company sends one.** A daily check catches applications SAVED for 3+ days with no confirmation: *"Did you apply to Acme? [Yes] [Not yet]"*.
- **Backfill on first setup:** the `email-check` job reads the `job-apps` label from `APP_MAIL_SINCE` onward, one batch per call; a manual GitHub Actions run calls it up to 30 times in a row (see [`docs/deploy.md`](docs/deploy.md)).

- **Why IMAP instead of the Gmail API:** the Gmail read scope is "restricted". An app that stays in Google's *Testing* mode has its refresh tokens expire every 7 days, so I'd have to log in again every week. IMAP with an app password works for a single-user personal app, runs locally, and needs no public webhook URL. The source is behind an `EmailSource` interface, so a forwarding webhook (forward the label to an inbound-parse address) can be added later for multiple users.
- **Classifiers use the strategy pattern too:** `EmailClassifier` has rule-based and LLM implementations, the same idea as the URL importers.
- **Privacy:** only the `job-apps` label is read, and only the subject and text body are stored.

### 2. Scheduler jobs

| Job | Runs | What it does |
|---|---|---|
| Follow-up reminders | Daily | Stage-specific: follow up 14 days after applying, thank-you note 24h after an interview, check-in 7 days after an interview. One `reminders` row per send, unique, so a reminder never goes out twice. |
| "Did you apply?" | Daily | SAVED for 3+ days with no confirmation email → one-click prompt to mark APPLIED or keep it saved. |
| Auto-ghost | Daily | APPLIED/OA/INTERVIEW with no status change in 30 days (14 if the posting has closed) → GHOSTED, `changed_by = SCHEDULER`. A later email reply moves it back. |
| Posting liveness | Daily | Re-checks the job board API or `job_url`. A 404 or "no longer accepting" sets `posting_closed_at`. |
| Interview prep | Night before | Emails the description snapshot, my notes, and the contacts for tomorrow's interviews. |
| Weekly digest | Sunday | Funnel, applications still waiting, this week vs. last week. |

**How jobs run on free hosting:** the free app sleeps when idle, so jobs can't rely on in-app timers. A GitHub Actions workflow calls a secret-protected `/internal/jobs/{job}` endpoint on a schedule, which wakes the app. Each job catches up on everything due since its last run and is safe to run twice, so late or missed runs fix themselves.

### 3. Later automation ideas
- **Browser extension:** a "Save to tracker" button that sends the page I'm already looking at, which handles LinkedIn and Workday. It could also detect Greenhouse/Lever "application submitted" pages and mark APPLIED right away.
- **Board watcher:** Greenhouse, Lever, and Ashby can *list* all of a company's jobs. Keep a watchlist of companies and keywords and get a daily email of new matches with one-click Save.
- **Calendar:** create interviews from `.ics` attachments in emails, and offer an ICS feed of interviews and reminders that my calendar can subscribe to.
- **Resume suggestion:** compare the job description with each resume version (Postgres full-text search, or pgvector) and suggest the best match. Later, take callback rates into account.
- **Follow-up drafts:** an LLM drafts the follow-up email to the recruiter contact. It is never sent automatically.

---

## Hard parts (resume and interview material)

- **Per-user data isolation.** Every query must be limited to the logged-in user. Getting this wrong is a real security bug.
- **State machine + transactions.** Moves outside the transition table are rejected, and a status change and its history insert happen together or not at all (`@Transactional`).
- **Idempotent automation.** The same email or reminder is never processed twice (unique `message_id`, unique reminder rows), and automated changes are recorded so they can be checked and undone.
- **Email matching and classification.** Linking a "Thanks for applying" email from a shared ATS sender to the right application, plus confidence thresholds and a review queue.
- **Analytics SQL.** Funnel and conversion queries using `GROUP BY`, `FILTER`, window functions, and `date_trunc`.
- **URL import.** Strategy pattern, external APIs, HTML parsing, SSRF protection that holds up against DNS tricks and redirects.
- **Full-text search.** Postgres `tsvector` search across company, title, notes, and the job description.
- **Testing against real infrastructure.** Testcontainers for Postgres, GreenMail for IMAP/SMTP, instead of mocks.

---

## Build plan

Usable first, then automate. Milestone 1 gets a live, usable app on my resume as early as possible, and each later milestone ships to the same live site.

| Milestone | Scope | Done when |
|---|---|---|
| **1. Usable + live** | Project setup (Gradle, Docker Compose Postgres, Flyway, Testcontainers, CI); register/login (session for UI, JWT for API); applications, companies, resumes, interviews, contacts; status state machine + `status_history`; search; stats endpoints; web UI (list, detail, add/edit, dashboard); Swagger; Dockerfile; deploy to Render | I'm tracking my real applications on the live site, and the link is on my resume |
| **2. Email ingestion + backfill** (done, live) | IMAP reader, matcher, rule classifier, confirmation-email handling, backfill of past months, `/inbox` review queue, sender rules | My past applications show up from my inbox with the right dates, and a real rejection email updates the status without my input |
| **3. Smart input + scheduler** | URL import (Greenhouse, Lever, Ashby APIs, JSON-LD, meta tags, SSRF-safe client); outbound email; scheduler (stage-specific reminders, "did you apply?", auto-ghost, posting liveness, interview prep, weekly digest) | Pasting a Greenhouse link fills the form, and stale applications get reminders and end up GHOSTED on their own |
| **4. Stretch** | Richer UI (likely React + TypeScript on the same REST API), browser extension, LLM classifier/extraction, board watcher, ICS feed, resume suggestion, resume file uploads | — |

---

## Draft resume bullet

> Built a Spring Boot + PostgreSQL job application tracker that updates itself: an email ingestion pipeline classifies recruiter emails and advances application status (with confidence thresholds and a review queue), scheduled jobs handle reminders, ghost detection and closed-posting checks, and URL import pulls jobs from Greenhouse/Lever/Ashby APIs and JSON-LD with SSRF protection. Audit-logged status history powers funnel analytics; integration-tested with Testcontainers and GreenMail in CI.

Real numbers so far (Dec 2026): 85 applications tracked from 216 emails; 72 of 107 status changes (67%) made automatically from email; a 111-email review queue cut to 1 by tuning on the real inbox; 1,036 tests.

---

## Related
- **Checkpoint 4 (CSE 3241)** is a Java/SQLite rental system that could also be converted to Spring Boot as practice before building this.
- **Personal finance tracker** is another Spring Boot + Postgres idea (double-entry ledger, CSV / Plaid Sandbox import).
