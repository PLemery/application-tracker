# Milestone 2 (Email Ingestion + Backfill) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The app reads Parker's Gmail `job-apps` label over IMAP, matches each email to an application, classifies it, and either moves the status (`changed_by = EMAIL`), creates the application from a confirmation email, or queues it in an `/inbox` review page. The same job backfills months of past mail so the tracker rebuilds Parker's history with correct dates.

**Architecture:** A new `ingest` feature package. A triggered job `email-check` (GitHub Actions, every 30 min) has two phases. **Fetch** copies new messages from IMAP into `inbound_emails` (state `RECEIVED`), in batches, resuming from a stored UID cursor. **Process** runs only once fetching has caught up, and handles `RECEIVED` emails oldest first by their `Date` header, each in its own transaction. Pure, unit-tested parts (MIME parsing, classifier, field extractor, matcher) feed an `EmailProcessor` that applies a fixed decision table through the existing `ApplicationStatusService`. Backfill is the same job with the cursor at zero.

**Tech Stack:** M1 stack (Java 25, Spring Boot 4.2.0, Postgres 17, Flyway, Thymeleaf + htmx, Testcontainers 2) plus `spring-boot-starter-mail` (Jakarta Mail / Angus), Jsoup (HTML → text), GreenMail JUnit 5 (fake IMAP server in tests).

**Spec:** `docs/superpowers/specs/2026-11-30-application-tracker-design.md` (§3 Email, §5 Email ownership / Deleting / Background jobs / Automation details, §6 M2 row) and `README.md` ("Feature: automation" §1, the `inbound_emails` schema, the transition table). Read both, and the M1 plan's Global Constraints (`docs/superpowers/plans/2026-11-30-m1-usable-live.md`), before any task.

## Global Constraints

- **Everything in the M1 plan's Global Constraints still applies** (package `dev.parkerlemery.tracker`, no H2/mocked repositories, `@IntegrationTest` for DB tests, `Clock` bean for "now", 404 for other users' resources, views not entities, no `th:utext`, no inline scripts/styles, Flyway migrations never edited after commit, conventional commits).
- **Branch:** all M2 work on `m2-email-ingestion`; one PR into `main` at the end (Task 11). Add `'m2-*'` to the push branches in `.github/workflows/ci.yml` in Task 1.
- **New package:** `dev.parkerlemery.tracker.ingest` (flat, like `applications`).
- **Gmail, read-only:** open the folder with `Folder.READ_ONLY`; never set flags, move, or delete mail. Only the configured folder (default `job-apps`) is read.
- **Store only** message id, sender address and display name, subject, `Date`, a **bulk-mail flag** (Task 2b), and the **text** body (HTML converted to text, capped at **20,000** chars). No attachments, no raw HTML, no headers beyond those.
- **Email content is untrusted input.** Anyone can send Parker mail that the filter labels. Render it only with `th:text`; never follow links in it; never fetch anything it references.
- **Single owner:** ingested emails attach only to the user whose email equals `app.owner-email`. The demo account never gets mail features (startup fails if `app.owner-email` equals `app.demo.email`).
- **Confidence threshold `0.9`** (spec): a status change or application creation happens automatically only when the classification (and, for creation, the extraction) is ≥ 0.9 and the transition is allowed. Everything else goes to `PENDING_REVIEW`.
- **Status changes only through `ApplicationStatusService`** (`applyAutomated(..., ChangedBy.EMAIL, sentAt, emailId)`), so history, undo and derived fields work unchanged.
- **Idempotent:** `UNIQUE (user_id, message_id)`; an email is processed at most once (only `RECEIVED` rows are processed; the state change is in the same transaction as its effects).
- **Config keys** (added to `AppProperties` in Task 1): `app.owner-email`, `app.mail.enabled` (default `false`), `app.mail.host` (`imap.gmail.com`), `app.mail.port` (`993`), `app.mail.ssl` (`true`), `app.mail.username`, `app.mail.password`, `app.mail.folder` (`job-apps`), `app.mail.since` (a `LocalDate`, the backfill start; default `2026-06-01`), `app.mail.fetch-batch` (`50`), `app.mail.process-batch` (`100`). Env vars: `APP_OWNER_EMAIL`, `APP_MAIL_ENABLED`, `APP_MAIL_USERNAME`, `APP_MAIL_PASSWORD`, `APP_MAIL_SINCE`.
- **The mail password never appears in logs or `toString()`.**
- **Dependencies:** `org.springframework.boot:spring-boot-starter-mail` (Boot-managed), `org.jsoup:jsoup` and `com.icegreen:greenmail-junit5` (test) at the latest stable versions on Maven Central when Task 1 runs; GreenMail must be the Jakarta line (2.1.x or later).

## Review Focus

Inputs the spec implies but no feature test would naturally hit. Each line names the owning task, which includes the pinning test.

1. **Backfill emails arrive out of order.** Gmail's "apply filter to existing conversations" labels old mail in no particular order, so a rejection can get a lower UID than its confirmation. Expected: the application ends REJECTED, created at the confirmation's date, with both history rows dated by the emails. Test in Task 7 (`backfillOutOfUidOrderEndsWithCorrectHistory`).
2. **Confirmation boilerplate that sounds like another stage**: "if your background matches, we'll reach out to schedule an interview", "unfortunately we can't respond to every applicant", and a rejection that opens with "Thank you for applying". Expected: APPLIED, APPLIED, REJECTED. Fixtures in Task 5.
3. **Two roles at the same company, and two confirmations for one job** (LinkedIn "application sent" plus the company's ATS "thanks for applying"). Expected: a second application is created only when the extracted title differs from every existing one; the duplicate confirmation links to the existing application; a non-confirmation email that can't be pinned to one role goes to the inbox. Tests in Tasks 4 and 6.
4. **Malformed or hostile email**: no `Message-ID`, HTML-only body, a 2 MB body, a `Date` in the future or missing, a non-UTF-8 charset or emoji subject, `<script>` in the subject or body. Expected: stored and processed without errors, the date clamped to "now", text capped, and markup shown as literal text on every page. Tests in Tasks 2 and 9.
5. **The job is re-run, overlaps, or dies mid-batch.** Expected: no email processed twice, no duplicate history rows or applications; one poison email doesn't block the rest. Tests in Task 7.

---

## File Structure

```
src/main/resources/db/migration/V3__inbound_emails.sql   inbound_emails, mail_sync_state, status_history FK
src/main/java/dev/parkerlemery/tracker/ingest/
  InboundEmail, InboundEmailRepository, InboundEmailState, DetectedStatus     storage
  EmailMessage, MimeMessages                                                  parsed email + MIME → text
  EmailSource, SyncCursor, FetchResult, ImapEmailSource, MailSyncStateRepository   IMAP reading
  Names                                                                       company/title normalization
  Classification, EmailClassifier, RuleClassifier                             status detection
  EmailExtraction, EmailFieldExtractor                                        company/title from templates
  MatchCandidate, MatchResult, EmailMatcher                                   email → application
  EmailProcessor                                                              the decision table
  EmailCheckJob, EmailRequeueJob                                              triggered jobs
  InboxService, InboxItem, AcceptCommand, LinkedEmailView, InboxApiController, InboxPageController
src/main/java/dev/parkerlemery/tracker/jobs/LocalJobScheduler.java            optional local timer
src/main/resources/templates/inbox/list.html, inbox/item.html                 review pages
src/test/resources/emails/*.eml                                               fixture corpus
src/test/java/dev/parkerlemery/tracker/ingest/*Test.java, support/MailIntegrationTest.java
```

Modified: `build.gradle.kts`, `AppProperties`, `ProductionChecks`, `application.yml`, `application-prod.yml`, `render.yaml`, `.env.example`, `ci.yml`, `jobs.yml`, `JobApplicationService`, `StatusHistoryEntry`, `StatusChangeView`, `ApplicationStatusService`, `NavAdvice`, `layout.html`, `applications/detail.html`, `DemoDataService`, `README.md`, `docs/deploy.md`.

---

### Task 0: Pre-flight (orchestrator, not a subagent)

- [ ] **Step 1:** `git checkout main && git pull && git checkout -b m2-email-ingestion`.
- [ ] **Step 2: M1 tidy-ups** (from the M1 ledger's HANDOFF): give Parker the Rulings R1–R28 list from `.superpowers/sdd/2026-11-30-m1-usable-live/progress.md`; ask them to delete the Render env vars `SERVER_TOMCAT_REMOTEIP_REMOTEIPHEADER` and `LOGGING_LEVEL_ORG_APACHE_CATALINA_VALVES_REMOTEIPVALVE`; then delete that M1 workspace folder.
- [ ] **Step 3: Send Parker one batched to-do list** (needed by Task 11, so they can do it while Tasks 1–10 run):
  1. Turn on Gmail 2-Step Verification, then create an app password (myaccount.google.com/apppasswords). **Don't paste it into chat**; keep it for the Render step.
  2. Create the Gmail label `job-apps`.
  3. Create a filter (Settings → Filters → Create) with the search in `docs/deploy.md` (Task 10 writes it; send the same text now), action "Apply the label: job-apps", and tick **"Also apply filter to matching conversations"**. That tick is what labels past mail for the backfill.
  4. Tell me the date your job search started (the backfill start, `APP_MAIL_SINCE`).

---

### Task 1: Schema, entity, configuration

**Files:**
- Create: `src/main/resources/db/migration/V3__inbound_emails.sql`, `ingest/InboundEmail.java`, `ingest/InboundEmailRepository.java`, `ingest/InboundEmailState.java`, `ingest/DetectedStatus.java`
- Modify: `build.gradle.kts`, `common/AppProperties.java`, `common/ProductionChecks.java`, `application.yml`, `application-prod.yml`, `render.yaml`, `.env.example`, `.github/workflows/ci.yml`
- Test: `ingest/InboundEmailSchemaTest.java`, `common/AppPropertiesTest.java` (extend), `common/ProdProfileStartupTest.java` (extend)

**Interfaces:**
- Produces: `enum InboundEmailState { RECEIVED, AUTO_APPLIED, LINKED, IGNORED, PENDING_REVIEW, ACCEPTED, DISMISSED }`. Meaning: `AUTO_APPLIED` = automation changed a status or created an application; `LINKED` = attached to an application with no change; `IGNORED` = confidently not a status email.
- Produces: `enum DetectedStatus { APPLIED, OA, INTERVIEW, OFFER, REJECTED, IGNORE, UNKNOWN }` with `Optional<ApplicationStatus> toStatus()` (empty for `IGNORE`/`UNKNOWN`).
- Produces: `InboundEmail` JPA entity over `inbound_emails`, with getters, a constructor `InboundEmail(long userId, EmailMessage message, Instant fetchedAt)` (Task 2 defines `EmailMessage`; create the record in this task with the fields listed in Task 2 so this compiles), and mutators `recordOutcome(InboundEmailState state, DetectedStatus detected, BigDecimal confidence, String rule, String extractedCompany, String extractedTitle, Long applicationId, Long[] candidateIds, String note, Instant processedAt)`, `resolve(InboundEmailState state, Long applicationId, String note, Instant at)`, `requeue()` (→ `RECEIVED`, clears outcome fields).
- Produces: `InboundEmailRepository extends JpaRepository<InboundEmail, Long>` with `Optional<InboundEmail> findByIdAndUserId(long id, long userId)`, `long countByUserIdAndState(long userId, InboundEmailState state)`, `List<Long> findReceivedIds(long userId, int limit)` (state `RECEIVED`, ordered `received_at, id`), and `boolean insertIfAbsent(long userId, EmailMessage m, Instant fetchedAt)` (native `INSERT … ON CONFLICT (user_id, message_id) DO NOTHING`; true if inserted).
- Produces: `AppProperties` gains `String ownerEmail` and `Mail mail` = `record Mail(boolean enabled, String host, int port, boolean ssl, String username, String password, String folder, LocalDate since, int fetchBatch, int processBatch)` whose `toString()` prints `password=****`.

- [ ] **Step 1: Write the failing schema tests** in `InboundEmailSchemaTest` (`@IntegrationTest`, `JdbcClient`):
  - `sameMessageIdTwiceForOneUserIsRejected` and `sameMessageIdForTwoUsersIsAllowed`.
  - `deletingApplicationKeepsEmailWithNullApplicationId` (spec §5 Deleting).
  - `linkingAnotherUsersApplicationIsRejected` (composite FK).
  - `historyRowCanReferenceEmailAndDeletingApplicationStillWorks`.
- [ ] **Step 2: Run them, expect FAIL** (`./gradlew test --tests '*InboundEmailSchemaTest'`: relation does not exist).
- [ ] **Step 3: Write `V3__inbound_emails.sql`:**

```sql
CREATE TABLE inbound_emails (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  message_id text NOT NULL,
  from_address text NOT NULL,
  from_name text,
  subject text NOT NULL DEFAULT '',
  received_at timestamptz NOT NULL,           -- the email's Date header (clamped to fetch time)
  body_text text NOT NULL DEFAULT '',
  state text NOT NULL DEFAULT 'RECEIVED' CHECK (state IN
    ('RECEIVED','AUTO_APPLIED','LINKED','IGNORED','PENDING_REVIEW','ACCEPTED','DISMISSED')),
  detected_status text CHECK (detected_status IN ('APPLIED','OA','INTERVIEW','OFFER','REJECTED','IGNORE','UNKNOWN')),
  confidence numeric(3,2),
  rule text,                                   -- id of the rule that fired, for tuning
  extracted_company text,
  extracted_title text,
  application_id bigint,
  candidate_ids bigint[],                      -- possible matches shown in the inbox
  note text,                                   -- outcome or reason for review, shown in the UI
  fetched_at timestamptz NOT NULL,
  processed_at timestamptz,
  version bigint NOT NULL DEFAULT 0,
  CONSTRAINT inbound_emails_user_message_uq UNIQUE (user_id, message_id),
  CONSTRAINT inbound_emails_application_fk FOREIGN KEY (application_id, user_id)
    REFERENCES applications(id, user_id) ON DELETE SET NULL (application_id)
);
CREATE INDEX inbound_emails_user_state_idx ON inbound_emails (user_id, state, received_at, id);
CREATE INDEX inbound_emails_application_idx ON inbound_emails (application_id);

ALTER TABLE status_history ADD CONSTRAINT status_history_inbound_email_fk
  FOREIGN KEY (inbound_email_id) REFERENCES inbound_emails(id) ON DELETE SET NULL;

CREATE TABLE mail_sync_state (
  source_key text PRIMARY KEY,                 -- "<username>:<folder>"
  uid_validity bigint NOT NULL,
  last_uid bigint NOT NULL,
  updated_at timestamptz NOT NULL
);
```
`SET NULL (application_id)` (Postgres 15+) nulls only that column; a plain `SET NULL` would also null `user_id` and fail.

- [ ] **Step 4: Entity, enums, repository** as in Interfaces. Map `candidate_ids` with `@JdbcTypeCode(SqlTypes.ARRAY) Long[]`, `version` with `@Version`.
- [ ] **Step 5: Config.** Add the Global Constraints keys to `application.yml` (`enabled: ${APP_MAIL_ENABLED:false}`, `username: ${APP_MAIL_USERNAME:}`, `password: ${APP_MAIL_PASSWORD:}`, `since: ${APP_MAIL_SINCE:2026-06-01}`, `owner-email: ${APP_OWNER_EMAIL:}`). `Mail`'s compact constructor: when `enabled`, require non-blank `username`, `password`, `host`, `folder`, non-null `since`, and batches > 0. `AppProperties`'s compact constructor: when `mail.enabled`, require non-blank `ownerEmail`, and reject `ownerEmail` equal (ignoring case) to `demo.email`. `ProductionChecks`: when `app.mail.enabled` is true, `requireSecret` for `app.mail.username`, `app.mail.password`, `app.owner-email`. Add the five env vars to `.env.example` (names only) and to `render.yaml` (`sync: false`, except `APP_MAIL_ENABLED` value `"false"`). Add the dependencies and `'m2-*'` to `ci.yml`.
- [ ] **Step 6: Extend `AppPropertiesTest`:** `mailEnabledWithoutPasswordFails`, `mailEnabledWithoutOwnerFails`, `ownerEqualToDemoEmailFails`, `mailToStringHidesPassword`. Extend `ProdProfileStartupTest` with `prodWithMailEnabledAndNoPasswordFailsStartup`.
- [ ] **Step 7: Run `./gradlew test`, expect all PASS.**
- [ ] **Step 8: Commit** `feat: inbound_emails schema and mail configuration`.

---

### Task 2: Parse MIME messages into text

**Files:**
- Create: `ingest/EmailMessage.java` (if Task 1 made a stub, finish it), `ingest/MimeMessages.java`
- Test: `ingest/MimeMessagesTest.java`, fixtures under `src/test/resources/emails/` (the parser cases below; Task 5 adds the classification corpus)

**Interfaces:**
- Produces: `record EmailMessage(String messageId, String fromAddress, String fromName, String subject, Instant sentAt, String bodyText)`. `fromAddress` lowercased; `fromName` may be null; `subject` and `bodyText` never null.
- Produces: `final class MimeMessages { static EmailMessage parse(MimeMessage message, Instant now) }` and, for tests and Task 5, `static EmailMessage parse(InputStream eml, Instant now)`.
- Produces: `static final int MAX_BODY_CHARS = 20_000`.

- [ ] **Step 1: Write failing tests** (build each `MimeMessage` in code or load a `.eml`):
  - `prefersPlainTextPart` (multipart/alternative with both).
  - `convertsHtmlOnlyBodyToTextKeepingLineBreaks` (`<p>Hi</p><p>Thanks for applying</p>` → two lines; `<script>`/`<style>` content dropped).
  - `missingMessageIdGetsStableSyntheticId` (same input twice → same id, starts with `<synthetic-`; sha-256 of from + Date + subject).
  - `usesDateHeaderThenFallsBackToNow` and `futureDateIsClampedToNow` (Date one day ahead → `now`).
  - `capsBodyAt20000Chars`.
  - `decodesEncodedWordSubjectAndLatin1Body` (`=?UTF-8?B?…?=` subject with emoji; `charset=ISO-8859-1` body with `é`).
  - `keepsMarkupAsLiteralTextInSubject` (`<script>alert(1)</script>` subject stays that string).
  - `ignoresAttachments` (a PDF part contributes nothing).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** Walk the MIME tree; first `text/plain` wins, else first `text/html` through Jsoup (block elements and `<br>` become newlines, then collapse 3+ newlines to 2). Missing `From` → `fromAddress = "unknown"`.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat: parse MIME email into stored text`.

---

### Task 2b: Bulk-mail flag (added at Parker's request; runs after Task 4)

Job alerts and newsletters are sent as bulk mail. The flag is one more signal that an email is a posting rather than an update about Parker's own application (Task 5 uses it).

**Files:**
- Create: `src/main/resources/db/migration/V4__inbound_email_bulk.sql`
- Modify: `ingest/EmailMessage.java`, `ingest/MimeMessages.java`, `ingest/InboundEmail.java`, `ingest/InboundEmailRepository.java`
- Test: `ingest/MimeMessagesTest.java`, `ingest/InboundEmailRepositoryTest.java` (extend both)

**Interfaces:**
- Produces: `EmailMessage` gains a trailing `boolean bulk` component, plus a 6-argument constructor that defaults `bulk` to false, so existing call sites and tests compile unchanged.
- Produces: `MimeMessages.parse` sets `bulk = true` when any of these headers is present: `List-Unsubscribe`, `List-Id`, or `Precedence` with the value `bulk`, `list` or `junk` (case-insensitive).
- Produces: `inbound_emails.is_bulk boolean NOT NULL DEFAULT false` (V4), mapped on `InboundEmail` as `isBulk()`, and written by `insertIfAbsent`.

- [ ] **Step 1: Write failing tests:** `listUnsubscribeMarksBulk`, `listIdMarksBulk`, `precedenceBulkMarksBulk`, `precedenceFirstClassIsNotBulk`, `noListHeadersIsNotBulk`; `InboundEmailRepositoryTest.insertIfAbsentStoresBulkFlag`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** (V4 migration, record component, parser, entity, insert).
- [ ] **Step 4: Run `./gradlew build`, expect PASS.**
- [ ] **Step 5: Commit** `feat: flag bulk-mail emails from list headers`.

---

### Task 3: IMAP source with a resumable cursor

**Files:**
- Create: `ingest/EmailSource.java`, `ingest/SyncCursor.java`, `ingest/FetchResult.java`, `ingest/ImapEmailSource.java`, `ingest/MailSyncStateRepository.java`
- Test: `ingest/ImapEmailSourceTest.java` (GreenMail, no Spring context), `ingest/MailSyncStateRepositoryTest.java` (`@IntegrationTest`)

**Interfaces:**
- Produces: `record SyncCursor(long uidValidity, long lastUid)` with `static SyncCursor START = new SyncCursor(0, 0)`.
- Produces: `record FetchResult(List<EmailMessage> messages, SyncCursor next, boolean complete)`; `complete` is true when no messages with UID > `next.lastUid()` remain.
- Produces: `interface EmailSource { FetchResult fetch(SyncCursor cursor, LocalDate since, int limit); String sourceKey(); }`.
- Produces: `@Component ImapEmailSource implements EmailSource`, built from `AppProperties.Mail` and `Clock`. `sourceKey()` = `username + ":" + folder`.
- Produces: `MailSyncStateRepository` (`JdbcClient`): `Optional<SyncCursor> load(String sourceKey)`, `void save(String sourceKey, SyncCursor cursor, Instant now)` (upsert), `void reset(String sourceKey)` (delete).

- [ ] **Step 1: Write failing tests** with `GreenMailExtension(ServerSetupTest.IMAP)`, a user whose login matches the configured username, and a folder named `job-apps` created in GreenMail:
  - `fetchesOnlyTheConfiguredFolder` (a message in INBOX is not returned).
  - `returnsMessagesInUidOrderUpToLimitAndResumes` (5 messages, limit 2 → 2, 2, 1; `complete` false, false, true).
  - `skipsMessagesBeforeSince` (`since` is compared with the IMAP internal date: `ReceivedDateTerm(GE, since)`).
  - `opensReadOnlySoMessagesStayUnread` (`\Seen` not set afterwards).
  - `uidValidityChangeRestartsFromZero` (cursor with a different `uidValidity` → fetches from UID 1).
  - `missingFolderFailsWithClearMessage` (exception message names the folder).
  - `MailSyncStateRepositoryTest.saveThenLoadRoundTrips` and `saveTwiceUpdates`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** One IMAP session per `fetch`, closed in `finally`. Connection and read timeouts 20 s (`mail.imap(s).connectiontimeout`, `.timeout`). Search `UID > lastUid AND received ≥ since`, sort by UID, take `limit`, parse each with `MimeMessages.parse(m, clock.instant())`. `next.lastUid` = highest UID returned (or unchanged if none). Never log the password.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat: read the job-apps label over IMAP with a resumable cursor`.

---

### Task 4: Name normalization and the matcher

**Files:**
- Create: `ingest/Names.java`, `ingest/MatchCandidate.java`, `ingest/MatchResult.java`, `ingest/EmailMatcher.java`
- Test: `ingest/NamesTest.java`, `ingest/EmailMatcherTest.java` (plain unit tests)

**Interfaces:**
- Consumes: `EmailMessage` (Task 2).
- Produces: `record EmailExtraction(String company, String title, double confidence)` (nullable strings, 0 when nothing was extracted) with `static EmailExtraction NONE`. Task 5's extractor returns it.
- Produces: `Names.companyKey(String name)`: lowercase, drop a trailing legal suffix (`inc`, `llc`, `ltd`, `corp`, `corporation`, `co`, `company`, `gmbh`, `plc`), strip non-alphanumerics. `"Stripe, Inc."` → `"stripe"`.
- Produces: `Names.senderCompanyKey(String fromAddress) → Optional<String>`: empty for ATS and mail-provider domains (`greenhouse.io`, `greenhouse-mail.io`, `lever.co`, `hire.lever.co`, `ashbyhq.com`, `smartrecruiters.com`, `icims.com`, `jobvite.com`, `workablemail.com`, `linkedin.com`, `indeed.com`, `indeedemail.com`, `hackerrank.com`, `codesignal.com`, `gmail.com`, `outlook.com`, `yahoo.com`); for `*.myworkday.com` the tenant (`acme.wd5.myworkday.com` → `acme`); otherwise the registrable label (`mail.stripe.com` → `stripe`, `acme.co.uk` → `acme`).
- Produces: `Names.containsPhrase(String text, String phrase)`: case-insensitive, whole words only.
- Produces: `Names.titlesMatch(String a, String b)`: true when the lowercase word sequences are equal or one contains the other (`"Software Engineer"` vs `"Software Engineer, Backend"` → true; `"Software Engineer"` vs `"Data Analyst"` → false).
- Produces: `record MatchCandidate(long applicationId, String companyName, String companyDomain, String title, ApplicationStatus status)`.
- Produces: `record MatchResult(Kind kind, Long applicationId, List<Long> candidateIds)` with `enum Kind { MATCHED, AMBIGUOUS, NONE }` and factories `matched(long)`, `ambiguous(List<Long>)`, `none()`.
- Produces: `@Component EmailMatcher` with `MatchResult match(EmailMessage email, EmailExtraction extraction, DetectedStatus status, List<MatchCandidate> candidates)`. Pure: no database.

- [ ] **Step 1: Write failing `NamesTest`** covering each example above.
- [ ] **Step 2: Write failing `EmailMatcherTest`:**
  - `matchesBySenderDomain` (`jobs@stripe.com`, candidate company "Stripe").
  - `matchesByStoredCompanyDomain` (company named "Block" with domain `squareup.com`, sender `@squareup.com`).
  - `atsSenderMatchesByDisplayNameThenSubject` (`"Lumora Hiring Team" <no-reply@us.greenhouse-mail.io>`).
  - `higherLevelWinsOverBodyMention` (subject names A, body mentions B → A).
  - `twoCompaniesAtSameLevelIsAmbiguous`.
  - `twoRolesAtCompanyResolvedByExtractedTitle`.
  - `twoRolesAtCompanyWithoutTitleIsAmbiguous`.
  - `confirmationWithNewTitleAtKnownCompanyIsNone` (status APPLIED, extracted title differs from every candidate → `NONE`, so Task 6 creates a new application).
  - `nonConfirmationWithUnmatchedTitleIsAmbiguous` (status REJECTED, same setup → `AMBIGUOUS` with that company's applications).
  - `shortCompanyNamesNeedSenderOrDisplayNameMatch` (company key under 3 chars, e.g. "X", is never matched from subject/body text).
  - `noCandidatesIsNone`.
- [ ] **Step 3: Run, expect FAIL.**
- [ ] **Step 4: Implement `match`:**

```
companies ← distinct companies among candidates
for level in [SENDER_DOMAIN, DISPLAY_NAME, SUBJECT, BODY_FIRST_2000_CHARS]:
    hits ← companies matching at this level
           (SENDER_DOMAIN: senderCompanyKey == companyKey(name) or == companyKey(stored domain's label);
            other levels: containsPhrase(text, name) or containsPhrase(text, extraction.company) naming that company)
    if hits non-empty: stop
if hits empty → NONE;  if |hits| > 1 → AMBIGUOUS(all their applications)
apps ← candidates of the hit company
if extraction.title present:
    titled ← apps with titlesMatch(title, extraction.title)
    if |titled| == 1 → MATCHED;  if |titled| > 1 → AMBIGUOUS(titled)
    if titled empty → status == APPLIED ? NONE : AMBIGUOUS(apps)
if |apps| == 1 → MATCHED else AMBIGUOUS(apps)
```
- [ ] **Step 5: Run, expect PASS.**
- [ ] **Step 6: Commit** `feat: match emails to applications by sender, name and title`.

---

### Task 5: Rule classifier, field extractor, fixture corpus

**Files:**
- Create: `ingest/Classification.java`, `ingest/EmailClassifier.java`, `ingest/RuleClassifier.java`, `ingest/EmailFieldExtractor.java` (`EmailExtraction` already exists from Task 4)
- Create: `src/test/resources/emails/*.eml` (table below). Fictional companies only; realistic ATS sender addresses and wording.
- Test: `ingest/RuleClassifierTest.java`, `ingest/EmailFieldExtractorTest.java` (parameterized over the corpus)

**Interfaces:**
- Produces: `record Classification(DetectedStatus status, double confidence, String rule)`.
- Produces: `interface EmailClassifier { Classification classify(EmailMessage email); }` (the README's strategy seam for a later LLM classifier).
- Produces: `@Component RuleClassifier implements EmailClassifier`. Looks at the subject and the first 5,000 body chars. Rules are an ordered list of `(id, status, confidence, Pattern)`; precedence **REJECTED > OFFER > INTERVIEW > OA > APPLIED > IGNORE**, and within the winning status the highest confidence. Nothing matches → `(UNKNOWN, 0.0, "none")`.
- Produces: `final class JobEvidence { static final int REQUIRED = 2; static int score(EmailMessage email) }`. It looks at the sender, the subject and the first 5,000 body chars, and counts each signal once.
  - **Strong signals (2 points each):**
    - the sender is an ATS or job-site domain from `Names`' list;
    - a distinctive phrase: "your candidacy", "talent acquisition", "hiring team", "recruiting team", "applying for the … (position|role)", "application for the … (position|role)".
  - **Normal signals (1 point each, whole words, case-insensitive):** position, role, job, opening, internship, candidate, resume/résumé/CV, recruiter, recruiting, hiring, interview.
  - An email "is about a job" when `score ≥ REQUIRED`. This is Parker's two-signal rule: a recruiter writing from a plain company address passes; an apartment, loan or school "application received" email does not.
- Produces: `@Component EmailFieldExtractor` with `EmailExtraction extract(EmailMessage email)`. Template patterns with named groups `company` and `title`. Cleans values (trim, strip trailing punctuation and a leading "the", collapse whitespace). Confidence `0.95` when both company and title come from templates. `0.0` when either is missing, longer than 120 chars, or spans lines. For `*.myworkday.com` senders, the company may come from the tenant (title-cased) when the template gives only the title.

Initial rules (ids are stored in `inbound_emails.rule`; exact regexes are the implementer's, the fixtures decide):

| id | status | conf | phrases (case-insensitive) |
|---|---|---|---|
| `reject-strong` | REJECTED | 0.95 | "decided to (move forward\|proceed\|pursue) with other candidates", "(will not\|won't\|not to) (be )?(moving\|move) forward with your (application\|candidacy)", "position has been filled", "not (been )?selected", "decided not to proceed" |
| `reject-weak` | REJECTED | 0.80 | "unfortunately" within 200 chars of "application" or "candidacy" |
| `offer` | OFFER | 0.95 | "pleased to (offer\|extend)", "offer letter", "extend (you )?an offer" |
| `interview-invite` | INTERVIEW | 0.92 | "(like\|love) to (schedule\|set up\|invite you)", "invit(e\|ation) .{0,30}interview", "your availability", "schedule (a\|an\|your) (call\|chat\|interview\|phone screen)" |
| `oa-platform` | OA | 0.95 | `hackerrank`, `codesignal`, `codility`, `hirevue`, "online assessment", "coding (challenge\|assessment)", "take-home" |
| `applied-confirm` | APPLIED | 0.95 | "thank(s\| you) for (applying\|your application\|your interest)", "(we('ve\| have)\|has been) received your application", "your application (was\|has been) (sent\|submitted\|received)" |
| `ignore-linkedin` | IGNORE | 0.95 | "your application was viewed", "jobs you may be interested in", "new jobs (for you\|matching)", "job alert" |
| `ignore-job-posting` | IGNORE | 0.92 | postings and invitations to apply, not confirmations: "(new\|recommended\|similar) (jobs?\|positions?\|roles?\|openings?)", "(is\|are) hiring", "(position\|role\|job) (is\|are) (now )?(available\|open)", "apply now", "you may be a (good\|great) fit", "based on your (profile\|preferences\|saved search)", "unsubscribe from (these\|job) alerts" |

**Bulk rule (Task 2b's flag):** if `email.bulk()` is true and no non-IGNORE rule fired at any confidence (Ruling M2-R10: a weak rejection must not become IGNORE), and the text contains any of "apply", "jobs", "positions", "openings", "hiring", the result is `(IGNORE, 0.90, "ignore-bulk-posting")`. Bulk alone never changes a confident status: a bulk-sent Greenhouse confirmation or rejection keeps its status.

**Postings and alerts must never become applications.** An email only counts as APPLIED when it *confirms* an application ("thank you for applying", "we received your application"). Postings that say "apply now" or "a new position is available" are IGNORE when they match the rule above, or UNKNOWN (so they go to review) when they don't. They are never APPLIED. Because APPLIED ranks above IGNORE, the `ignore-job-posting` phrases must not appear in the `applied-confirm` patterns. When Parker then applies, the separate confirmation email creates the application.

Each phrase that also occurs in confirmation boilerplate must not fire there. "if … we'll reach out to schedule an interview" must not trigger `interview-invite`, and "unfortunately we can't respond to every applicant" must not trigger `reject-weak`. Exclude conditional and generic forms ("if", "may", "every applicant").

Fixture corpus (each `.eml` has `From`, `Subject`, `Date`, `Message-ID` and a realistic body):

| file | expected status | expected company / title |
|---|---|---|
| `greenhouse-confirmation.eml` | APPLIED | Lumora / Backend Engineer |
| `greenhouse-confirmation-interview-boilerplate.eml` | APPLIED | Lumora / Platform Engineer |
| `lever-confirmation.eml` | APPLIED | Brightpath Labs / Software Engineer, New Grad |
| `ashby-confirmation.eml` | APPLIED | Quillstack / Software Engineer |
| `workday-confirmation.eml` (`acme.wd5.myworkday.com`, subject names only the title) | APPLIED | Acme / Associate Software Developer |
| `linkedin-easy-apply-sent.eml` ("Your application was sent to Fernway") | APPLIED | Fernway / Java Developer |
| `confirmation-unfortunately-boilerplate.eml` | APPLIED | Orbitly / Software Engineer I |
| `greenhouse-rejection-thanks-opening.eml` | REJECTED | — |
| `lever-rejection.eml` | REJECTED | — |
| `rejection-unfortunately-only.eml` | REJECTED, conf < 0.9 | — |
| `hackerrank-invite.eml` | OA | — |
| `codesignal-invite.eml` | OA | — |
| `recruiter-schedule-interview.eml` | INTERVIEW | — |
| `offer.eml` | OFFER | — |
| `linkedin-application-viewed.eml` | IGNORE | — |
| `linkedin-job-alert.eml` | IGNORE | — |
| `newsletter-mentions-interview-tips.eml` | UNKNOWN | — |
| `company-new-position-alert.eml` (from `careers@lumora.com`: "A new position is available: Backend Engineer. Apply now") | IGNORE | — |
| `linkedin-company-is-hiring.eml` ("Brightpath Labs is hiring: Software Engineer. You may be a great fit") | IGNORE | — |
| `indeed-recommended-jobs.eml` ("Recommended jobs based on your profile … apply now") | IGNORE | — |
| `bulk-careers-digest.eml` (`List-Unsubscribe` header; "This week at Quillstack: we're hiring across teams", none of the posting phrases above) | IGNORE via `ignore-bulk-posting` | — |
| `bulk-greenhouse-rejection.eml` (`List-Unsubscribe` header and a strong rejection phrase) | REJECTED (bulk doesn't override) | — |
| `recruiter-direct-confirmation.eml` (from `jane.doe@fernway.com`, no ATS: "Thanks for applying for the Java Developer role") | APPLIED, `JobEvidence` ≥ 2 | Fernway / Java Developer |
| `apartment-application-received.eml` (property-management sender: "We've received your application for Unit 4B at Parkview Residences") | any status; `JobEvidence` < 2 | — |

- [ ] **Step 1: Write the fixtures.**
- [ ] **Step 2: Write failing parameterized tests:** `classifiesFixture(file, status)` asserting the status and, for every row except `rejection-unfortunately-only`, confidence ≥ 0.9; `rejectionWithOnlyUnfortunatelyIsBelowThreshold`; `extractsCompanyAndTitle(file, company, title)` for the APPLIED rows with confidence ≥ 0.9; `noExtractionFromRejectionsOrNewsletters`; `overlongTitleIsNotConfident`; `JobEvidenceTest`: every APPLIED fixture scores ≥ 2, `apartment-application-received` scores < 2, and each signal counts only once (an email that says "role" five times scores 1).
- [ ] **Step 3: Run, expect FAIL.**
- [ ] **Step 4: Implement** the classifier and extractor until the corpus passes. Don't special-case fixture file names or companies.
- [ ] **Step 5: Run, expect PASS.**
- [ ] **Step 6: Commit** `feat: rule-based email classifier and field extractor with fixture corpus`.

---

### Task 6: Email-created applications and the processor

**Files:**
- Modify: `applications/JobApplicationService.java`, `applications/StatusHistoryEntry.java`, `applications/StatusChangeView.java`, `applications/ApplicationStatusService.java`
- Create: `ingest/EmailProcessor.java`
- Test: `applications/JobApplicationServiceTest.java` (extend), `ingest/EmailProcessorTest.java` (`@IntegrationTest`; inserts `inbound_emails` rows directly)

**Interfaces:**
- Consumes: Tasks 1, 4 and 5; `ApplicationStatusService.applyAutomated(userId, appId, to, ChangedBy.EMAIL, occurredAt, inboundEmailId)` (M1).
- Produces: `JobApplicationService.createFromEmail(long userId, CreateApplicationCommand cmd, long inboundEmailId) → ApplicationDetails`. Same as `create`, but the creation history row has `changed_by = EMAIL` and `inbound_email_id` set (`StatusHistoryEntry.creation` gains `ChangedBy` and `Long inboundEmailId` parameters; the existing call passes `MANUAL, null`).
- Produces: `ApplicationStatusService.latestChangeAt(long userId, long appId) → Optional<Instant>` (occurred_at of the latest effective row).
- Produces: `StatusChangeView` gains a trailing `Long inboundEmailId` component (the JSON API gets an extra field; nothing else changes).
- Produces: `@Service EmailProcessor` with `@Transactional InboundEmailState process(long emailId)`, which acts only on a `RECEIVED` row (otherwise it returns the current state and does nothing), plus `@Transactional(propagation = REQUIRES_NEW) void markFailed(long emailId, String reason)` (→ `PENDING_REVIEW`, note `"Couldn't process automatically: " + reason`).
- Produces: candidate loading via `JdbcClient`: the owner's applications joined to companies, as `List<MatchCandidate>`.

The decision table (`note` texts are shown in the UI; keep them):

| # | Condition | State | Effect / note |
|---|---|---|---|
| 1 | status IGNORE, conf ≥ 0.9 | IGNORED | link if MATCHED; "Not a status update" |
| 2 | status UNKNOWN or conf < 0.9 | PENDING_REVIEW | link if MATCHED; "Not sure what this email means" |
| 3 | MATCHED, app already at target | LINKED | "Already {Status}" |
| 4 | MATCHED, target APPLIED, app past APPLIED (OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN) | LINKED | "Confirmation for an application that has moved on" |
| 5 | MATCHED, email older than `latestChangeAt` | LINKED if the target is APPLIED, else PENDING_REVIEW (ruling M2-R18; link the application) | "Older than the application's latest change" |
| 6 | MATCHED, transition allowed | AUTO_APPLIED | `applyAutomated(..., EMAIL, sentAt, emailId)`; "Moved to {Status}" |
| 7 | MATCHED, transition not allowed | PENDING_REVIEW | "Can't move from {From} to {To} automatically" |
| 8 | AMBIGUOUS | PENDING_REVIEW | store `candidate_ids`; "Matches more than one application" |
| 9 | NONE, target APPLIED, extraction ≥ 0.9, `JobEvidence.score ≥ REQUIRED` | AUTO_APPLIED | `createFromEmail` with company, title, initial APPLIED at `sentAt`, `foundVia` LINKEDIN for `linkedin.com` senders, INDEED for `indeed.com`/`indeedemail.com`, else null; "Created application" |
| 10 | NONE, otherwise | PENDING_REVIEW | "May not be about a job" when `JobEvidence.score < REQUIRED`, else "No matching application" |

Always store `detected_status`, `confidence`, `rule`, `extracted_company`, `extracted_title`, `processed_at`.

- [ ] **Step 1: Write failing tests.** One test per table row (`row1IgnoredEmailIsLinkedNotQueued` … `row10UnknownCompanyGoesToReview`), plus:
  - `createdApplicationHasEmailCreationRowDatedBySentAt` (history row `changed_by = EMAIL`, `inbound_email_id` set, `applied_at` = Date header).
  - `secondConfirmationForSameJobLinksInsteadOfDuplicating` (LinkedIn email then Greenhouse email for the same company and title → one application; the second email is LINKED).
  - `secondRoleAtSameCompanyCreatesSecondApplication`.
  - `nonJobApplicationReceivedGoesToReviewNotCreated` (the apartment fixture: no application created, PENDING_REVIEW, note "May not be about a job").
  - `recruiterFromCompanyAddressCreatesApplication` (the recruiter-direct fixture).
  - `jobPostingAlertNeverCreatesOrMovesAnApplication`: the `company-new-position-alert` fixture is IGNORED, and no application is created or changed. The case where Lumora is already tracked as SAVED is covered too, and it must stay SAVED.
  - `processingANonReceivedEmailDoesNothing` (call `process` twice → one history row).
  - `otherUsersApplicationsAreNeverCandidates`.
  - `JobApplicationServiceTest.createFromEmailRecordsEmailSource`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** in the order: classify → extract → load candidates → match → table. Check row 5 before calling `applyAutomated`: an exception inside the transaction would mark it rollback-only.
- [ ] **Step 4: Run, expect PASS** (also run the full suite: `StatusChangeView` changed).
- [ ] **Step 5: Commit** `feat: process inbound emails into status changes, new applications or review items`.

---

### Task 7: The `email-check` job, requeue job, scheduling

**Files:**
- Create: `ingest/EmailCheckJob.java`, `ingest/EmailRequeueJob.java`, `jobs/LocalJobScheduler.java`, `src/test/java/dev/parkerlemery/tracker/support/MailIntegrationTest.java`
- Modify: `.github/workflows/jobs.yml`
- Test: `ingest/EmailCheckJobTest.java` (`@MailIntegrationTest`), `ingest/EmailRequeueJobTest.java`

**Interfaces:**
- Consumes: `EmailSource`, `MailSyncStateRepository`, `InboundEmailRepository.insertIfAbsent/findReceivedIds`, `EmailProcessor.process/markFailed`, `UserService` (look up the owner by email; add `Optional<User> findByEmail(String)` if missing).
- Produces: `EmailCheckJob implements TriggeredJob`, `name() = "email-check"`, `run()` returns fetched + processed:
  1. Mail disabled → return 0.
  2. Owner account missing, or a demo account → throw `IllegalStateException` (the run is recorded FAILED and the Action fails visibly).
  3. **Fetch:** `cursor = load(sourceKey).orElse(START)`, `fetch(cursor, since, fetchBatch)`. In **one** transaction, `insertIfAbsent` each message and `save` the cursor.
  4. **Process only if `complete`:** for each id from `findReceivedIds(owner, processBatch)`, call `process(id)`. On a `RuntimeException`, log it and call `markFailed(id, ex.getMessage())`, then go on to the next email.
- Produces: `EmailRequeueJob`, `name() = "email-requeue"`: for the owner, sets every `PENDING_REVIEW` email that a user hasn't touched back to `RECEIVED` (via `requeue()`), returns the count. Used after rules are tuned (Task 11).
- Produces: `@MailIntegrationTest` = `@IntegrationTest` + `@TestPropertySource(properties = { "app.mail.enabled=true", "app.mail.host=localhost", "app.mail.port=3143", "app.mail.ssl=false", "app.mail.username=owner@test.local", "app.mail.password=test-pass", "app.owner-email=owner@test.local", "app.mail.since=2020-01-01" })`. All mail integration tests use exactly this, so they share one extra context. Each test class registers `GreenMailExtension(ServerSetupTest.IMAP)` with per-method lifecycle and calls `MailSyncStateRepository.reset(sourceKey)` in `@BeforeEach`. The owner user is created once if absent.
- Produces: `LocalJobScheduler`, `@Profile("local-jobs")`, `@EnableScheduling`: calls `JobRunner.run("email-check")` every 30 minutes (first run after 1 minute), swallowing `JobAlreadyRunningException`.

- [ ] **Step 1: Write failing tests:**
  - `newConfirmationCreatesApplication` (deliver a fixture to GreenMail `job-apps`, run, assert application + AUTO_APPLIED).
  - `backfillOutOfUidOrderEndsWithCorrectHistory` (deliver the rejection first, then the confirmation dated a week earlier, using a second `EmailCheckJob` built in the test through its package-private constructor with the same beans and a copy of `AppProperties.Mail` whose `fetchBatch` is 1: run 1 and run 2 fetch only, run 3 processes; final status REJECTED, history APPLIED@confirmation date → REJECTED@rejection date).
  - `fetchNotCompleteMeansNoProcessing`.
  - `runningTwiceProcessesNothingNew` (second run returns 0, no new history rows).
  - `poisonEmailGoesToReviewAndOthersStillProcess` (one row the processor throws on, e.g. a `@MockitoSpyBean` on the classifier throwing for one subject).
  - `disabledMailReturnsZero` (plain `@IntegrationTest` context; mail is off by default).
  - `EmailRequeueJobTest.requeuesUntouchedPendingOnly` (ACCEPTED/DISMISSED/AUTO_APPLIED untouched).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement** the jobs and the scheduler.
- [ ] **Step 4: Update `jobs.yml`:**
  - Add the schedule `- cron: "*/30 * * * *"` (email-check).
  - Choose the job: `JOB: ${{ inputs.job || (github.event.schedule == '*/30 * * * *' && 'email-check') || 'demo-reset' }}`.
  - Add a `workflow_dispatch` input `repeat` (default `1`, the description says "max 30, for backfill"). The step loops up to `repeat` times and stops early when the response's `items` (read with `jq`) is 0. Keep the existing curl flags.
  - Update the header comment.
- [ ] **Step 5: Run `./gradlew test`, expect PASS.**
- [ ] **Step 6: Commit** `feat: email-check job with batched backfill, requeue job and schedule`.

---

### Task 8: Inbox service and API

**Files:**
- Create: `ingest/InboxService.java`, `ingest/InboxItem.java`, `ingest/AcceptCommand.java`, `ingest/LinkedEmailView.java`, `ingest/InboxApiController.java`
- Test: `ingest/InboxServiceTest.java`, `ingest/InboxApiTest.java` (`@IntegrationTest`)

**Interfaces:**
- Produces: `record InboxItem(long id, String fromAddress, String fromName, String subject, Instant receivedAt, String bodyText, InboundEmailState state, DetectedStatus detectedStatus, BigDecimal confidence, String rule, String note, String extractedCompany, String extractedTitle, Long applicationId, String applicationLabel, List<CandidateView> candidates)` with nested `record CandidateView(long applicationId, String label, ApplicationStatus status)`. Label = `"{Company} — {Title}"`. Candidates are filtered to the user's own existing applications.
- Produces: `record AcceptCommand(Long applicationId, ApplicationStatus status, String newCompanyName, String newTitle)`. Exactly one of `applicationId` or (`newCompanyName` and `newTitle`) is required (400 otherwise). `status == null` means link only.
- Produces: `record LinkedEmailView(long id, Instant receivedAt, String subject, InboundEmailState state, String note)`.
- Produces: `InboxService`:
  - `List<InboxItem> pending(long userId)` (oldest first).
  - `List<InboxItem> handled(long userId, int limit)` (newest `processed_at` first; states other than RECEIVED and PENDING_REVIEW).
  - `long pendingCount(long userId)`.
  - `InboxItem get(long userId, long id)` (404 when not owned).
  - `InboxItem accept(long userId, long id, AcceptCommand cmd)`: only from PENDING_REVIEW (409 "This email was already handled" otherwise). Existing application → `applyAutomated(..., EMAIL, receivedAt, id)` when `status` is non-null. New application → `createFromEmail` with initial `status` (default APPLIED). The email becomes ACCEPTED and linked, with note "Accepted: {outcome}".
  - `void dismiss(long userId, long id)` (only from PENDING_REVIEW).
  - `InboxItem reopen(long userId, long id)` (from LINKED, IGNORED or DISMISSED back to PENDING_REVIEW).
  - `List<LinkedEmailView> forApplication(long userId, long appId)`.
- Produces: `/api/v1/inbox` endpoints (JWT chain): `GET /inbox`, `GET /inbox/{id}`, `POST /inbox/{id}/accept` (body `AcceptCommand`), `POST /inbox/{id}/dismiss`, `POST /inbox/{id}/reopen`. Errors as `ProblemDetail`, in the M1 controllers' style and Swagger annotations.

- [ ] **Step 1: Write failing tests:**
  - `acceptAppliesDetectedStatusDatedByEmail`.
  - `acceptCanOverrideStatus`.
  - `acceptLinkOnlyChangesNothing`.
  - `acceptCreatesNewApplication`.
  - `acceptInvalidTransitionIs409AndEmailStaysPending`.
  - `acceptOlderThanLatestChangeIs400WithMessage`.
  - `doubleAcceptSecondIs409` (also via the `@Version` race: two service calls).
  - `dismissThenReopen`.
  - `otherUsersEmailIs404OnEveryEndpoint`.
  - `otherUsersApplicationIdInAcceptIs404`.
  - `candidatesExcludeDeletedApplications`.
  - `unauthenticatedApiIs401`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Commit** `feat: inbox review service and API`.

---

### Task 9: Inbox pages, nav badge, email links on the application page

**Files:**
- Create: `ingest/InboxPageController.java`, `templates/inbox/list.html`, `templates/inbox/item.html`
- Modify: `common/NavAdvice.java` (add `inbox` section and a `pendingInboxCount` model attribute for signed-in users), `templates/layout.html` (nav link "Inbox", with the count when > 0), `applications/ApplicationDetailController.java` + `templates/applications/detail.html` ("Emails" section; the timeline's "by email" tag links to `/inbox/{inboundEmailId}`), `static/css/app.css` (only if needed)
- Test: `ingest/InboxPageTest.java`, `applications/ApplicationDetailPageTest.java` (extend)

**Interfaces:**
- Consumes: `InboxService` (Task 8).
- Produces routes (session chain, CSRF):
  - `GET /inbox` (tabs: `?tab=review` default, `?tab=handled`).
  - `GET /inbox/{id}`.
  - `POST /inbox/{id}/accept` (form fields `applicationId`, `status`, `newCompanyName`, `newTitle`; status option `""` = "No status change").
  - `POST /inbox/{id}/dismiss`, `POST /inbox/{id}/reopen`.
  - With htmx, POSTs return the item fragment replaced by a one-line result: e.g. "Moved Lumora — Backend Engineer to Rejected." with a link to the application and, when a status changed, an Undo button posting to the application's existing undo route. Without htmx, they redirect to `/inbox` with a flash.

Page content per pending item: subject, sender, date in the user's zone, the detected status with confidence as a percentage, the note, the body in a `<details>` (`white-space: pre-wrap`, `th:text`). Two forms:
- **"Apply to an application":** a select listing the suggested candidates first, then all the user's applications; a status select preset to the detected status.
- **"Create a new application":** company and title preset from the extraction; status preset.

Plus a Dismiss button. The empty review tab says "Nothing to review. New emails are checked every 30 minutes."

- [ ] **Step 1: Write failing tests:**
  - `inboxListsPendingOldestFirst`.
  - `handledTabShowsOutcomes`.
  - `acceptFormMovesStatusAndShowsUndo` (htmx header).
  - `acceptWithoutHtmxRedirectsWithFlash`.
  - `acceptWithoutCsrfIs403`.
  - `otherUsersItemIs404`.
  - `htmlInSubjectAndBodyIsEscaped` (subject `<script>alert(1)</script>` appears as `&lt;script&gt;`).
  - `navShowsPendingCount`.
  - `detailPageListsLinkedEmailsAndLinksTimelineTag`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement**, reusing the M1 layout fragments, flash, date formatting and htmx redirect helpers.
- [ ] **Step 4: Run, expect PASS.** Then start the app (`./gradlew bootRun`), insert a few rows by hand or with the demo seed from Task 10, and look at `/inbox` in a browser at desktop and phone widths.
- [ ] **Step 5: Commit** `feat: inbox review pages and email links on applications`.

---

### Task 9b: Learn from Parker's clicks: sender rules (added at Parker's request)

When Parker dismisses or accepts an inbox item, they can tell the app to remember that sender, so the same kind of email is handled automatically next time.

**Files:**
- Create: `src/main/resources/db/migration/V5__sender_rules.sql`, `ingest/SenderRule.java`, `ingest/SenderRuleAction.java`, `ingest/SenderRuleRepository.java`, `ingest/SenderRuleView.java`
- Modify: `ingest/EmailProcessor.java`, `ingest/JobEvidence.java` (or the processor's call to it), `ingest/InboxService.java`, `ingest/AcceptCommand.java`, `ingest/InboxApiController.java`, `ingest/InboxPageController.java`, `templates/inbox/list.html`, `templates/inbox/item.html`
- Test: `ingest/SenderRulesTest.java` (`@IntegrationTest`), plus additions to `EmailProcessorTest`, `InboxApiTest` and `InboxPageTest`

**Interfaces:**
- Produces: the V5 schema:
  ```sql
  CREATE TABLE sender_rules (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    from_address text NOT NULL,           -- lowercased
    from_name text NOT NULL DEFAULT '',   -- '' when the email had none
    action text NOT NULL CHECK (action IN ('IGNORE','TRUST')),
    created_at timestamptz NOT NULL,
    CONSTRAINT sender_rules_user_sender_uq UNIQUE (user_id, from_address, from_name)
  );
  ```
  A rule matches on **address and display name together**. A shared ATS address (`no-reply@us.greenhouse-mail.io`) sends mail for every company and is told apart by its display name ("Lumora Hiring Team"). Saving a rule for a sender that already has one replaces its action.
- Produces: `enum SenderRuleAction { IGNORE, TRUST }`; `SenderRuleRepository.find(long userId, String fromAddress, String fromName) → Optional<SenderRule>`; `record SenderRuleView(long id, String fromAddress, String fromName, SenderRuleAction action, Instant createdAt)`.
- Produces: the effect in `EmailProcessor`, checked right after classification:
  - **IGNORE:** applies only when the classification is IGNORE or UNKNOWN, or below 0.9. Then the state is IGNORED with the note "Ignored: you asked to ignore this sender". **It never overrides a confident status**, so a rejection from an ignored sender is still applied or queued as usual.
  - **TRUST:** the sender counts as a strong job signal (+2 to `JobEvidence`), as if it were an ATS. It never lowers the 0.9 confidence threshold.
- Produces: `InboxService.dismiss(long userId, long id, boolean ignoreSender)` and `AcceptCommand` with a trailing `boolean trustSender` field (an extra constructor keeps the old 4-argument shape). Also `List<SenderRuleView> senderRules(long userId)` and `void deleteSenderRule(long userId, long ruleId)` (404 when the rule isn't the user's).
- Produces: API `GET /api/v1/inbox/sender-rules` and `DELETE /api/v1/inbox/sender-rules/{id}`. The dismiss endpoint accepts `?ignoreSender=true`; the accept body accepts `trustSender`.
- Produces: UI changes.
  - The Dismiss form gets the checkbox "Always ignore emails from {name} <{address}>".
  - The Accept forms get "Trust {name} <{address}> as a job sender".
  - The Handled tab gets a "Sender rules" section listing the rules, each with a Remove button (CSRF; htmx removes the row).

- [ ] **Step 1: Write failing tests:**
  - `ignoredSenderAlertIsIgnoredNotQueued` (an UNKNOWN email from an ignored sender → IGNORED).
  - `ignoredSenderNeverOverridesConfidentStatus` (a strong rejection from an ignored sender still moves the application to REJECTED).
  - `sharedAtsAddressIsDistinguishedByDisplayName` (ignoring "Lumora Hiring Team" leaves "Fernway Hiring Team" on the same address unaffected).
  - `trustedSenderLetsRecruiterConfirmationCreateApplication` (a confirmation that scores 1 on its own text creates the application once its sender is trusted).
  - `dismissWithIgnoreSenderCreatesRule`, `acceptWithTrustSenderCreatesRule`, `savingRuleTwiceReplacesAction`.
  - `otherUsersRuleIs404AndNeverApplies`.
  - `senderRuleNameWithMarkupIsEscaped`.
  - `removeRuleFromHandledTab`.
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run `./gradlew build`, expect PASS.**
- [ ] **Step 5: Commit** `feat: remember senders to ignore or trust from inbox decisions`.

---

### Task 10: Demo seed and documentation

**Files:**
- Modify: `demo/DemoDataService.java`, `README.md`, `docs/deploy.md`, `.env.example` (check)
- Test: `demo/DemoDataServiceTest.java` (extend)

**Interfaces:**
- Consumes: `InboundEmail`, `createFromEmail` / `applyAutomated` (or direct inserts, matching how `DemoDataService` already seeds history).

- [ ] **Step 1: Write failing tests:** `resetSeedsInboxItems` (at least 2 PENDING_REVIEW, 1 AUTO_APPLIED with an EMAIL history row, 1 IGNORED, all fictional); `resetTwiceLeavesSameCounts`; `resetDeletesDemoEmailsOnly` (another user's emails are untouched).
- [ ] **Step 2: Run, expect FAIL.**
- [ ] **Step 3: Implement.** The reset deletes the demo user's `inbound_emails` before its applications. The seed is fixed (no randomness), like the existing seed.
- [ ] **Step 4: Run, expect PASS.**
- [ ] **Step 5: Docs.**
  - `docs/deploy.md`: new "Email ingestion (Gmail)" section:
    - The four Parker steps from Task 0 Step 3.
    - The filter search: `from:(greenhouse.io OR greenhouse-mail.io OR lever.co OR ashbyhq.com OR myworkday.com OR smartrecruiters.com OR icims.com OR jobvite.com OR workablemail.com OR jobs-noreply@linkedin.com OR hackerrank.com OR codesignal.com) OR subject:("thank you for applying" OR "thanks for applying" OR "your application" OR "application received" OR "interview" OR "assessment" OR "candidate" OR "position" OR "role" OR "recruiter" OR "opportunity") OR "your candidacy" OR "talent acquisition" OR "hiring team"`. Explain that the filter is deliberately broad: the app's own checks (job signals, 0.9 confidence, `/inbox` review) handle the noise. Add an optional tip for excluding known non-job senders (`-from:` / `-subject:(lease OR apartment OR rental)`).
    - The Render env vars (`APP_MAIL_ENABLED=true`, `APP_MAIL_USERNAME`, `APP_MAIL_PASSWORD`, `APP_OWNER_EMAIL`, `APP_MAIL_SINCE`).
    - How to run the backfill (Actions → Jobs → Run workflow, job `email-check`, repeat `30`, repeated until a run reports 0 items).
    - How to re-run review items after a rules change (`email-requeue`, then `email-check`).
    - Rotating the app password.
  - `README.md`:
    - Status line: M2 live.
    - Schema: move `inbound_emails` into the current tables, with the real columns and states, and add `mail_sync_state`.
    - API list: add `reopen`.
    - Automation section: describe the fetch → process phases and the decision table in short form.
    - Build plan: mark M2.
- [ ] **Step 6: Commit** `feat: demo inbox seed; docs for Gmail setup and backfill`.

---

### Task 11: Milestone review, merge, deploy, first backfill (orchestrator + Parker)

- [ ] **Step 1: Whole-branch code review** via `superpowers:requesting-code-review`, plus a security review. Focus: hostile email content (escaping, no fetching), isolation of inbox items and candidate ids, the owner-only rule and the demo guard, password handling and logging, CSRF on the inbox forms, idempotency. Fix every important finding, with tests, before continuing.
- [ ] **Step 2: PR.** `gh pr create --base main --head m2-email-ingestion` with a summary and test evidence. Wait for CI to go green, then merge (keep the history).
- [ ] **Step 3: Deploy with mail off** (Render auto-deploys from `main` after checks pass). Smoke-test: the demo inbox shows the seeded items; `email-check` run by hand returns `{"items":0}` while mail is disabled.
- [ ] **Step 4: Parker enters the mail secrets.** Write the variable names (never the values) into a scratchpad file and open it for Parker. Parker pastes the app password and the other values into Render → Environment, with `APP_MAIL_ENABLED=true`. Render redeploys.
- [ ] **Step 5: First backfill.** Run the `Jobs` workflow by hand (`email-check`, repeat 30), repeating until a run reports 0 items. Check `job_runs` for failures.
- [ ] **Step 6: Check-in #3.** Report to Parker:
  - counts by state;
  - applications created;
  - status changes made;
  - the review queue size;
  - the top `rule` / `note` values among PENDING_REVIEW items.

  Ask them to skim `/applications` and `/inbox` for anything wrong. Tune rules and fixtures from what they report (each real miss becomes a new anonymized fixture with a failing test first), ship via a PR, then run `email-requeue` and `email-check`.
- [ ] **Step 7: Confirm the exit criteria** (spec §6): the backfill recreated past applications with correct dates, and a new real email produced a correct update or inbox item. Update the README status, and the resume bullet with real numbers when there are enough.
