# Milestone 1 (Usable + Live) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A deployed, free-hosted Spring Boot app where Parker can log in, track job applications through their stages (with backdating, undo and corrections), search them, and see a stats dashboard. A demo account lets recruiters look around, and a JWT REST API with Swagger docs is included.

**Architecture:** One Spring Boot 4 app, packaged by feature. Thymeleaf + htmx pages and a JSON API under `/api/v1` both call the same services. Services return view records, never entities. PostgreSQL holds an append-only `status_history` that all stats are computed from with SQL. Background work runs through a token-protected `/internal/jobs/{name}` endpoint called by GitHub Actions, because the free host sleeps.

**Tech Stack:** Java 25, Spring Boot 4.2.0 (Spring Security 7, Hibernate 7, Jackson 3), Gradle 9.9.3 (Kotlin DSL), PostgreSQL 17, Flyway, Thymeleaf, htmx 2.0.11, Pico.css 2.1.1, Chart.js 4.6.2, springdoc-openapi 3.2.1, JUnit 5, MockMvc, Testcontainers 2, Docker, GitHub Actions, Render (free), Neon (free).

**Spec:** `docs/superpowers/specs/2026-11-30-application-tracker-design.md` (approved), plus `README.md` for the schema, API list, transition table and stat definitions. Read both before starting any task.

## Global Constraints

- Group `dev.parkerlemery`, base package `dev.parkerlemery.tracker`, artifact `application-tracker`.
- Java toolchain **25**, auto-downloaded via `org.gradle.toolchains.foojay-resolver-convention` **1.0.0** in `settings.gradle.kts`. Spring Boot **4.2.0**, Gradle wrapper **9.9.3**.
- PostgreSQL **17** everywhere: `compose.yaml`, Testcontainers (`postgres:17`), Neon.
- Boot 4 specifics: Jackson 3 (`tools.jackson.*`), Spring Security 7 (lambda DSL only; `AntPathRequestMatcher` is gone, so use string patterns or `PathPatternRequestMatcher`), Testcontainers 2 (`org.testcontainers.postgresql.PostgreSQLContainer`).
- **No H2 and no mocked repositories.** Every test touching the database uses `@IntegrationTest` (Task 1), which uses a real Postgres via Testcontainers. Tests create their own users with unique emails and never truncate tables. `@Nested` classes with `@TestPropertySource` create extra Spring contexts (and containers); use them only where a test needs a different property value.
- **Per-user isolation:** every query on user-owned data filters by user id. Another user's resource returns **404** from the API and the pages, never 403.
- **Controllers never receive JPA entities.** Services return records (views). `spring.jpa.open-in-view=false`.
- **Status changes go only through `ApplicationStatusService`** (Task 9). `PUT`/edit never changes status.
- **Time:** store `timestamptz` / `Instant`. Get "now" from the injected `java.time.Clock` bean, never `Instant.now()`. The user's timezone (`users.timezone`) is used only for display and for day/week bucketing.
- **API:** all JSON endpoints under `/api/v1`, errors as RFC 9457 `ProblemDetail`.
- **Templates:** only `th:text` / `th:value` / `th:attr` / `th:data-*`. **Never `th:utext`.** No inline `<script>` or `style=""` in templates (a CSP forbids them, see Task 5). Data for JS goes in `data-*` attributes.
- **Front-end libraries are committed**, never loaded from a CDN: `src/main/resources/static/vendor/htmx-2.0.11.min.js`, `vendor/pico-2.1.1.min.css`, `vendor/chart-4.6.2.umd.min.js`.
- **Secrets only from environment variables.** `.env` is git-ignored; `.env.example` lists names only. The `prod` profile has no defaults for secrets, so startup fails if one is missing.
- **Flyway:** never edit a migration after its task is committed; add a new `V{n}__*.sql`.
- **Branch:** all M1 work on `m1-usable-live`; one PR into `main` at the end (Task 21). Commit after every task with a conventional message (`feat:`, `test:`, `chore:`, `docs:`).
- **Config properties** (bound by `AppProperties`, Task 3): `app.default-timezone` (default `America/New_York`), `app.registration.enabled`, `app.jwt.secret` (≥ 32 bytes after Base64 decoding), `app.jwt.ttl` (default `PT2H`), `app.jobs.token`, `app.demo.enabled`, `app.demo.email` (default `demo@example.com`), `app.demo.password`.

## Review Focus

Inputs the spec implies but no feature test would naturally hit. Each line names the owning task, which includes the pinning test.

1. **IDs belonging to another user inside request bodies** (`resumeId` on create/update, `companyId` paths, interview/contact ids). Expected: 404, and nothing is linked. The DB also enforces it with composite foreign keys (Task 2). Tests in Tasks 8 and 11.
2. **The same thing entered twice**: company `" stripe "` vs `"Stripe"`, the same job URL twice, a double-clicked status button or two open tabs. Expected: one company; a friendly 409 / form error (never a 500); no duplicate history rows. Tests in Tasks 6, 8, 9 and 14.
3. **Dates near boundaries**: an "applied on" date of today (must not count as "in the future"), a change dated earlier than the previous change, an application at 11:30 pm New York time on a Sunday (weekly chart must bucket by Parker's week, not UTC). Tests in Tasks 9, 12 and 14.
4. **Expired session during an htmx click.** Expected: the browser goes to `/login`; the login page must not be swapped into a page fragment. Test in Task 5.
5. **User text containing HTML, `%`/`_`, quotes or emoji** (company `<script>alert(1)</script>`, a search for `100%`). Expected: shown escaped, the search matches literally, nothing breaks. Tests in Tasks 10 and 13.

---

## File Structure

```
settings.gradle.kts, build.gradle.kts, gradlew*, gradle/wrapper/*
compose.yaml                         local Postgres 17 (auto-started by spring-boot-docker-compose)
Dockerfile, .dockerignore, render.yaml, .env.example
.github/workflows/ci.yml             build + test on push/PR
.github/workflows/jobs.yml           scheduled calls to /internal/jobs/*
docs/deploy.md                       deploy + secrets runbook
src/main/resources/
  application.yml, application-prod.yml
  db/migration/V1__core_schema.sql, V2__job_runs.sql
  templates/layout.html, auth/*.html, applications/*.html, dashboard.html, resumes.html, error.html
  static/css/app.css, static/js/app.js, static/vendor/*
src/main/java/dev/parkerlemery/tracker/
  ApplicationTrackerApplication.java
  common/      AppProperties, TimeConfig, errors (NotFoundException, ConflictException, BadRequestException),
               ApiExceptionHandler, PageExceptionHandler, CurrentUserId + resolver, OpenApiConfig, WebConfig
  auth/        User, UserRepository, UserService, AppUserPrincipal, AppUserDetailsService, LoginAttemptService,
               JwtService, AuthApiController, AuthPageController, SecurityConfig, HtmxAwareEntryPoint
  companies/   Company, Contact, repositories, CompanyService, ContactService, CompanyApiController, ContactApiController
  resumes/     Resume, ResumeRepository, ResumeService, ResumeApiController, ResumePageController
  applications/ JobApplication, ApplicationStatus, FoundVia, SalaryPeriod, ChangedBy, StatusHistoryEntry,
               repositories, JobApplicationService, StatusTransitions, ApplicationStatusService,
               ApplicationQueryRepository, ApplicationApiController, ApplicationPageController, ApplicationForm
  interviews/  Interview, InterviewType, InterviewRepository, InterviewService, InterviewApiController
  stats/       StatsRepository, StatsService, StatsApiController, DashboardPageController
  jobs/        TriggeredJob, JobRunner, JobRunRepository, JobTokenFilter, JobTriggerController
  demo/        DemoDataService, DemoResetJob, DemoAccountInitializer
src/test/java/dev/parkerlemery/tracker/
  IntegrationTest, TestcontainersConfiguration, TestApplicationTrackerApplication,
  support/TestUsers, support/ApiAuth, plus one *Test per feature class under test
```

---

### Task 1: Project scaffold, test harness, CI

**Files:**
- Create: everything from Spring Initializr (below), `.gitattributes`, `compose.yaml`, `src/main/resources/application.yml`, `src/test/java/.../IntegrationTest.java`, `.github/workflows/ci.yml`, `.env.example`
- Modify: `.gitignore` (merge Initializr entries into the existing file, keep existing ones), `README.md` (add "Run locally" section)
- Delete: `HELP.md`, `application.properties`
- Test: `src/test/java/dev/parkerlemery/tracker/ApplicationTrackerApplicationTests.java`

**Interfaces:**
- Produces: `@IntegrationTest` meta-annotation = `@SpringBootTest` + `@Import(TestcontainersConfiguration.class)` + `@AutoConfigureMockMvc` + `@ActiveProfiles("test")`. Every later DB/web test uses it so Spring reuses one context and one container per run.
- Produces: `TestcontainersConfiguration` with a `@ServiceConnection PostgreSQLContainer` on `postgres:17`.

- [ ] **Step 1: Create the branch and generate the project**

```bash
git checkout -b m1-usable-live
T="$(mktemp -d)"
curl -s https://start.spring.io/starter.zip -d type=gradle-project-kotlin -d language=java \
  -d bootVersion=4.2.0 -d javaVersion=25 -d groupId=dev.parkerlemery -d artifactId=application-tracker \
  -d name=application-tracker -d packageName=dev.parkerlemery.tracker \
  -d dependencies=web,thymeleaf,security,oauth2-resource-server,data-jpa,flyway,postgresql,validation,actuator,testcontainers,docker-compose \
  -o "$T/starter.zip" && unzip -q "$T/starter.zip" -d "$T/p"
rsync -a --exclude .gitignore --exclude HELP.md "$T/p/" ./
```
Then merge the useful lines from `$T/p/.gitignore` into the existing `.gitignore` by hand. Don't overwrite it.

- [ ] **Step 2: Adjust the build**
  - `settings.gradle.kts`: add `plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }`.
  - `build.gradle.kts`: add `implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")`.
  - Test config and `compose.yaml`: replace `postgres:latest` with `postgres:17`. In `compose.yaml` set DB/user/password to `tracker`/`tracker`/`tracker`.

- [ ] **Step 3: Write `application.yml`**
  - `spring.application.name=application-tracker`
  - `spring.config.import=optional:file:.env[.properties]`
  - `spring.jpa.open-in-view=false`, `spring.jpa.hibernate.ddl-auto=validate`
  - `server.port=${PORT:8080}`
  - `management.endpoints.web.exposure.include=health`, `management.endpoint.health.probes.enabled=true`
  - `springdoc.swagger-ui.path=/swagger-ui.html`
  - Dev defaults: the `app.*` keys from Global Constraints, with `app.registration.enabled=true`, `app.demo.enabled=false`, a clearly-labelled dev-only `app.jwt.secret` (Base64 of 32+ random bytes, comment `# DEV ONLY`), and `app.jobs.token=dev-jobs-token`.
  - Add `.env.example` listing `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `APP_JWT_SECRET`, `APP_JOBS_TOKEN`, `APP_REGISTRATION_ENABLED`, `APP_DEMO_ENABLED`, `APP_DEMO_PASSWORD`, with no values.

- [ ] **Step 4: Write the failing test**

```java
@IntegrationTest
class ApplicationTrackerApplicationTests {
    @Autowired MockMvcTester mvc;

    @Test void contextLoads() {}

    @Test void healthIsUpAndPublic() {
        assertThat(mvc.get().uri("/actuator/health")).hasStatusOk()
            .bodyJson().extractingPath("$.status").isEqualTo("UP");
    }
}
```

- [ ] **Step 5: Run it.** `./gradlew test --tests '*ApplicationTrackerApplicationTests'`. Expected: FAIL, because `IntegrationTest` doesn't exist and health is behind security (401 or 302).

- [ ] **Step 6: Create `IntegrationTest` and a temporary `auth/SecurityConfig.java`**

The temporary `SecurityConfig` permits `/actuator/health` and keeps the default form login for everything else. Task 4 replaces it.

- [ ] **Step 7: Run it.** Same command. Expected: PASS (2 tests).

- [ ] **Step 8: Add CI** in `.github/workflows/ci.yml`:
  - Trigger on `push` and `pull_request` to `main`, plus `push` on `m1-*`.
  - Runs on `ubuntu-latest`.
  - Steps: `actions/checkout@v4`, `actions/setup-java@v4` (temurin 25), `gradle/actions/setup-gradle@v4`, `./gradlew build`.
  - Upload `build/reports/tests` as an artifact when the build fails.

- [ ] **Step 9: Add a README "Run locally" section.**
  - Prerequisites: OrbStack/Docker. Java comes from the Gradle toolchain.
  - `./gradlew bootRun` starts Postgres automatically via compose; open http://localhost:8080.
  - `./gradlew test`.

- [ ] **Step 10: Run `./gradlew build`.** Expected: BUILD SUCCESSFUL.

- [ ] **Step 11: Commit** with `chore: scaffold Spring Boot 4.2 project with Testcontainers, CI`, then push the branch.

---

### Task 2: Core database schema (V1)

**Files:**
- Create: `src/main/resources/db/migration/V1__core_schema.sql`
- Modify: `README.md` "Database schema" block (add `is_undo`, `version`, `is_demo`)
- Test: `src/test/java/dev/parkerlemery/tracker/SchemaTest.java`

**Interfaces:**
- Produces: tables `users`, `companies`, `contacts`, `resumes`, `applications`, `interviews`, `status_history` exactly as below. Every later task maps to these names.

- [ ] **Step 1: Write the failing tests** (use `JdbcClient` directly; raw inserts are fine here)

```java
@IntegrationTest
class SchemaTest {
    @Autowired JdbcClient jdbc;
    // helper: long user() inserts a user with a unique email and returns its id

    @Test void companyNamesAreUniquePerUserIgnoringCase() {
        long u = user();
        insertCompany(u, "Stripe");
        assertThatThrownBy(() -> insertCompany(u, "stripe")).isInstanceOf(DuplicateKeyException.class);
        insertCompany(user(), "Stripe"); // another user may reuse it
    }

    @Test void applicationCannotPointAtAnotherUsersCompanyOrResume() {
        long a = user(), b = user();
        long bCompany = insertCompany(b, "Acme");
        assertThatThrownBy(() -> insertApplication(a, bCompany, null))
            .isInstanceOf(DataIntegrityViolationException.class);
        long bResume = insertResume(b, "v1");
        long aCompany = insertCompany(a, "Acme");
        assertThatThrownBy(() -> insertApplication(a, aCompany, bResume))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void deletingAResumeUnlinksApplicationsButKeepsThem() {
        // insert app with resume; delete resume; app row exists, resume_id IS NULL, user_id unchanged
    }

    @Test void rejectsUnknownStatusAndInvertedSalaryRange() { /* CHECK violations */ }

    @Test void deletingAnApplicationRemovesHistoryEvenWithUndoLinks() {
        // insert app + 2 history rows where row1.reverted_by_id = row2.id; DELETE app succeeds; 0 history rows
    }
}
```

- [ ] **Step 2: Run it.** `./gradlew test --tests '*SchemaTest'`. Expected: FAIL (`relation "users" does not exist`).

- [ ] **Step 3: Write `V1__core_schema.sql`**

```sql
CREATE TABLE users (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  email text NOT NULL,
  password_hash text NOT NULL,
  timezone text NOT NULL,
  is_demo boolean NOT NULL DEFAULT false,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX users_email_uq ON users (lower(email));

CREATE TABLE companies (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name text NOT NULL CHECK (length(btrim(name)) > 0),
  domain text,
  website text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, user_id)
);
CREATE UNIQUE INDEX companies_user_name_uq ON companies (user_id, lower(name));

CREATE TABLE contacts (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  company_id bigint NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
  name text NOT NULL,
  email text,
  role text,
  linkedin_url text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX contacts_company_idx ON contacts (company_id);

CREATE TABLE resumes (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  label text NOT NULL CHECK (length(btrim(label)) > 0),
  file_url text,
  created_at timestamptz NOT NULL DEFAULT now(),
  UNIQUE (id, user_id)
);
CREATE UNIQUE INDEX resumes_user_label_uq ON resumes (user_id, lower(label));

CREATE TABLE applications (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id bigint NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  company_id bigint NOT NULL,
  resume_id bigint,
  title text NOT NULL CHECK (length(btrim(title)) > 0),
  job_url text,
  location text,
  found_via text CHECK (found_via IN ('LINKEDIN','INDEED','COMPANY_SITE','REFERRAL','RECRUITER','JOB_BOARD','OTHER')),
  status text NOT NULL CHECK (status IN ('SAVED','APPLIED','OA','INTERVIEW','OFFER','REJECTED','GHOSTED','WITHDRAWN')),
  salary_min integer CHECK (salary_min >= 0),
  salary_max integer CHECK (salary_max >= 0),
  salary_currency text CHECK (salary_currency ~ '^[A-Z]{3}$'),
  salary_period text CHECK (salary_period IN ('YEAR','HOUR')),
  notes text,
  description_snapshot text,
  posting_closed_at timestamptz,
  applied_at timestamptz,
  last_status_change_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version bigint NOT NULL DEFAULT 0,
  search_vector tsvector GENERATED ALWAYS AS (
    to_tsvector('english', coalesce(title,'') || ' ' || coalesce(location,'') || ' ' ||
                           coalesce(notes,'') || ' ' || coalesce(description_snapshot,''))) STORED,
  CONSTRAINT applications_company_fk FOREIGN KEY (company_id, user_id) REFERENCES companies(id, user_id),
  CONSTRAINT applications_resume_fk FOREIGN KEY (resume_id, user_id) REFERENCES resumes(id, user_id)
    ON DELETE SET NULL (resume_id),
  CONSTRAINT applications_salary_range CHECK (salary_min IS NULL OR salary_max IS NULL OR salary_min <= salary_max),
  CONSTRAINT applications_user_job_url_uq UNIQUE (user_id, job_url)
);
CREATE INDEX applications_user_status_idx ON applications (user_id, status);
CREATE INDEX applications_search_idx ON applications USING gin (search_vector);

CREATE TABLE interviews (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  application_id bigint NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  scheduled_at timestamptz NOT NULL,
  type text NOT NULL CHECK (type IN ('PHONE_SCREEN','TECHNICAL','BEHAVIORAL','ONSITE','FINAL','OTHER')),
  notes text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX interviews_application_idx ON interviews (application_id);

CREATE TABLE status_history (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  application_id bigint NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
  old_status text,
  new_status text NOT NULL,
  occurred_at timestamptz NOT NULL,
  recorded_at timestamptz NOT NULL DEFAULT now(),
  changed_by text NOT NULL CHECK (changed_by IN ('MANUAL','EMAIL','SCHEDULER','EXTENSION')),
  is_correction boolean NOT NULL DEFAULT false,
  is_undo boolean NOT NULL DEFAULT false,
  reverted_by_id bigint REFERENCES status_history(id),
  inbound_email_id bigint   -- FK added in M2 when inbound_emails exists
);
CREATE INDEX status_history_app_idx ON status_history (application_id, id);
```
Apply the same status CHECK list to `old_status` (nullable) and `new_status`.

- [ ] **Step 4: Run it.** Expected: PASS (5 tests). `contextLoads` still passes (`ddl-auto=validate` has no entities yet).

- [ ] **Step 5: Update the README schema block** to mention `is_undo`, `version` and `is_demo`. Note that "an undo row is marked `is_undo`".

- [ ] **Step 6: Commit** with `feat: core database schema with per-user composite foreign keys`.

---

### Task 3: Users, registration service, app properties, clock

**Files:**
- Create: `common/AppProperties.java`, `common/TimeConfig.java`, `common/BadRequestException.java`, `common/ConflictException.java`, `common/NotFoundException.java`, `auth/User.java`, `auth/UserRepository.java`, `auth/UserService.java`, `auth/EmailAlreadyRegisteredException.java`, `auth/AppUserPrincipal.java`, `auth/AppUserDetailsService.java`, `test/.../support/TestUsers.java`
- Test: `auth/UserServiceTest.java`

**Interfaces:**
- Produces: `@ConfigurationProperties("app") record AppProperties(String defaultTimezone, Registration registration, Jwt jwt, Jobs jobs, Demo demo)`, with nested records `Registration(boolean enabled)`, `Jwt(String secret, Duration ttl)`, `Jobs(String token)`, `Demo(boolean enabled, String email, String password)`.
- Produces: `Clock` bean (`Clock.systemUTC()`).
- Produces: `NotFoundException(String resource)` (message `"<resource> not found"`), `ConflictException(String message)`, `BadRequestException(String message)`, all unchecked.
- Produces: `UserService.register(String email, String rawPassword, String timezone) -> User`, which:
  - trims and lowercases the email;
  - requires a password of at least 10 characters and **at most 72 UTF-8 bytes** (BCrypt's limit; Spring Security 7 throws above it), else `BadRequestException`;
  - uses `app.default-timezone` when `timezone` is blank;
  - throws `BadRequestException` for an invalid zone;
  - throws `EmailAlreadyRegisteredException extends ConflictException` for a duplicate.
- Produces: `UserService.createDemoUser(String email, String rawPassword) -> User` (`is_demo = true`).
- Produces: `UserService.timezoneOf(long userId) -> ZoneId`.
- Produces: `record AppUserPrincipal(long id, String email, String passwordHash, boolean demo, boolean locked) implements UserDetails`. `getUsername()` returns the email; `isAccountNonLocked()` returns `!locked`.
- Produces: `AppUserDetailsService` (looks up by email ignoring case; `locked` is `false` until Task 5 wires in `LoginAttemptService`).
- Produces (test): `TestUsers.create() -> TestUser(long id, String email, String password)`, which registers `user-<uuid>@test.local` with password `correct-horse-battery`.

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class UserServiceTest {
    @Autowired UserService users; @Autowired PasswordEncoder encoder;

    @Test void normalizesEmailAndHashesPassword() {
        User u = users.register("  Parker@Example.COM ", "long-enough-pw", null);
        assertThat(u.getEmail()).isEqualTo("parker@example.com");
        assertThat(u.getPasswordHash()).isNotEqualTo("long-enough-pw");
        assertThat(encoder.matches("long-enough-pw", u.getPasswordHash())).isTrue();
        assertThat(u.getTimezone()).isEqualTo("America/New_York");
    }
    @Test void rejectsDuplicateEmailIgnoringCase() { /* register x@y.com, then X@Y.com -> EmailAlreadyRegisteredException */ }
    @Test void rejectsShortPassword() { /* "short" -> BadRequestException */ }
    @Test void rejectsPasswordOver72Bytes() { /* 40 x "é" (80 bytes) -> BadRequestException, not a 500 */ }
    @Test void rejectsUnknownTimezone() { /* "Mars/Olympus" -> BadRequestException */ }
    @Test void userDetailsLookupIgnoresCase() { /* loadUserByUsername("PARKER@...") returns principal with same id */ }
}
```

- [ ] **Step 2: Run it.** `./gradlew test --tests '*UserServiceTest'`. Expected: FAIL (classes missing).

- [ ] **Step 3: Implement** the classes listed above.
  - `PasswordEncoder` bean: `PasswordEncoderFactories.createDelegatingPasswordEncoder()`.
  - Enable `@ConfigurationPropertiesScan` on the main class.

- [ ] **Step 4: Run it.** Expected: PASS (5 tests). `./gradlew test` all green, including `ddl-auto=validate` against `users`.

- [ ] **Step 5: Commit** with `feat: user registration service, app properties, clock`.

---

### Task 4: API security, JWT login, current-user resolution, error format, Swagger

**Files:**
- Create: `auth/JwtService.java`, `auth/AuthApiController.java`, `common/CurrentUserId.java`, `common/CurrentUserIdArgumentResolver.java`, `common/WebConfig.java`, `common/ApiExceptionHandler.java`, `common/OpenApiConfig.java`, `test/.../support/ApiAuth.java`
- Modify: `auth/SecurityConfig.java` (replace the Task 1 temporary config)
- Test: `auth/AuthApiTest.java`, `common/ApiExceptionHandlerTest.java`

**Interfaces:**
- Consumes: `UserService`, `AppUserDetailsService`, `AppProperties`, `Clock`.
- Produces: `JwtService.issue(AppUserPrincipal user) -> String`. HS256, `sub` = user id as a string, claim `email`, `exp` = now + `app.jwt.ttl`. Also `JwtService.ttl() -> Duration`.
- Produces: `SecurityConfig` filter chains:
  - `@Order(2) apiChain`: `securityMatcher("/api/**")`, stateless, CSRF disabled, `oauth2ResourceServer(jwt)`, only `/api/v1/auth/register` and `/api/v1/auth/login` permitted (**not** `/api/v1/auth/**`, which would expose `/me`), everything else authenticated.
  - `@Order(3) webChain`: placeholder in this task (permit `/actuator/health`, `/actuator/health/**`, `/swagger-ui/**`, `/v3/api-docs/**`, `/swagger-ui.html`; everything else authenticated with default form login). Task 5 replaces it.
  - Order 1 is reserved for Task 17.
- Produces: `JwtDecoder` / `JwtEncoder` beans from `app.jwt.secret`. Fail at startup if the decoded key is shorter than 32 bytes.
- Produces: `@CurrentUserId long userId` controller parameter, resolved from an `AppUserPrincipal` principal (web) or a `Jwt` principal (`Long.parseLong(jwt.getSubject())`).
- Produces: `ApiExceptionHandler` (`@RestControllerAdvice(annotations = RestController.class)`, `@Order(Ordered.HIGHEST_PRECEDENCE)`), mapping to `ProblemDetail`:
  - `NotFoundException` → 404
  - `ConflictException` → 409
  - `BadRequestException`, `MethodArgumentNotValidException`, `HttpMessageNotReadableException` → 400. Field errors go in an `errors` property: `[{field, message}]`.
  - `ObjectOptimisticLockingFailureException` → 409 with detail `"This application was changed elsewhere. Reload and try again."`
  - `LockedException` → 429; other `AuthenticationException` (e.g. `BadCredentialsException`) → 401.
  - `MethodArgumentTypeMismatchException` and `HandlerMethodValidationException` (used by `@Min`/`@Max` on request params) → 400.
  - Implement it by extending `ResponseEntityExceptionHandler`, so Spring MVC's built-in exceptions already come out as `ProblemDetail`.
- Produces endpoints:
  - `POST /api/v1/auth/register {email, password, timezone?}` → 201 `{id, email}`. When `app.registration.enabled=false`: 403 ProblemDetail, title `"Registration is disabled"`.
  - `POST /api/v1/auth/login {email, password}` → 200 `{accessToken, tokenType: "Bearer", expiresIn}` (expiresIn in seconds). Bad credentials → 401 ProblemDetail. Login authenticates through the `AuthenticationManager` obtained from `AuthenticationConfiguration.getAuthenticationManager()` (**not** a hand-built `ProviderManager`), so authentication events are published and Task 5's lockout applies.
- Produces: `OpenApiConfig` with title "Application Tracker API" and an HTTP bearer security scheme `bearerAuth` applied globally.
- Produces (test): `ApiAuth.bearer(TestUser u) -> RequestPostProcessor`, which adds `Authorization: Bearer <JwtService.issue(...)>`.

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class AuthApiTest {
    @Autowired MockMvcTester mvc; @Autowired TestUsers testUsers;

    @Test void registerThenLoginReturnsUsableToken() {
        // POST register -> 201; POST login -> 200 with accessToken, tokenType "Bearer", expiresIn 7200
        // GET /api/v1/auth/me with "Bearer <token>" -> 200 {id, email}
    }
    @Test void loginWithWrongPasswordIs401ProblemDetail() {
        // status 401, content-type application/problem+json
    }
    @Test void protectedEndpointWithoutTokenIs401() { /* GET /api/v1/auth/me -> 401 */ }
    @Test void tamperedTokenIs401() { /* flip one character of the signature -> 401 */ }
    @Test void registrationDisabledReturns403() {
        // in @Nested class with @TestPropertySource(properties = "app.registration.enabled=false")
    }
    @Test void swaggerUiAndApiDocsArePublic() {
        // GET /v3/api-docs -> 200 and JSON contains "bearerAuth"
    }
}
```
Add `GET /api/v1/auth/me` → `{id, email}` in `AuthApiController` (it's used by the tests and the API docs).

```java
class ApiExceptionHandlerTest {  // plain unit test of the advice
    @Test void notFoundBecomes404ProblemDetail() { /* handler.handle(new NotFoundException("Application")) -> status 404, detail "Application not found" */ }
    @Test void optimisticLockBecomes409() { /* ... */ }
    @Test void lockedBecomes429() {}
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** the files listed above.
- [ ] **Step 4: Run them.** Expected: PASS. `./gradlew test` all green.
- [ ] **Step 5: Commit** with `feat: JWT API auth, current-user resolution, ProblemDetail errors, OpenAPI`.

---

### Task 5: Web login and registration, layout, lockout, htmx-aware auth, security headers

**Files:**
- Create: `auth/AuthPageController.java`, `auth/LoginAttemptService.java`, `auth/AuthEventsListener.java`, `auth/HtmxAwareEntryPoint.java`, `templates/layout.html`, `templates/auth/login.html`, `templates/auth/register.html`, `static/css/app.css`, `static/js/app.js`, `static/vendor/*` (3 files, downloaded from the npm registry tarballs or the projects' official release files, exact versions from Global Constraints)
- Modify: `auth/SecurityConfig.java` (`webChain`), `auth/AppUserDetailsService.java` (set `locked`)
- Test: `auth/WebAuthTest.java`, `auth/LoginAttemptServiceTest.java`

**Interfaces:**
- Produces: `webChain` (`@Order(3)`, no `securityMatcher`):
  - Form login at `/login` (`usernameParameter("email")`), success → `/applications`, failure → `/login?error`.
  - Logout via `POST /logout` → `/login?logout`.
  - CSRF on (default session repository).
  - Permitted: `/login`, `/register`, `/css/**`, `/js/**`, `/vendor/**`, `/favicon.ico`, `/actuator/health`, `/actuator/health/**`, `/swagger-ui.html`, `/swagger-ui/**`, `/v3/api-docs/**`, `/error`. Everything else authenticated.
  - `exceptionHandling.authenticationEntryPoint(new HtmxAwareEntryPoint("/login"))`.
- Produces: `HtmxAwareEntryPoint`. If the request has `HX-Request: true`, respond **401** with header `HX-Redirect: /login`. Otherwise redirect to `/login`.
- Produces: headers on `webChain`:
  - CSP `default-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; object-src 'none'; frame-ancestors 'none'; form-action 'self'; base-uri 'self'`, applied to every path **except** `/swagger-ui/**`, `/swagger-ui.html`, `/v3/api-docs/**` (use a `DelegatingRequestMatcherHeaderWriter` with a negated matcher).
  - `Referrer-Policy: same-origin`.
- Produces: `LoginAttemptService` (uses `Clock`, in-memory `ConcurrentHashMap`):
  - `isLocked(String email) -> boolean`, `recordFailure(String email)`, `recordSuccess(String email)`.
  - Rule: **5 failures within 15 minutes lock the email for 15 minutes**. Keys are lowercased.
- Modifies: `ApiExceptionHandler` only if Task 4 missed the `LockedException` → 429 mapping.
- Produces: `AuthEventsListener`. On `AuthenticationFailureBadCredentialsEvent` → `recordFailure`; on `AuthenticationSuccessEvent` → `recordSuccess`. `AppUserDetailsService` sets `locked = loginAttemptService.isLocked(email)`, so a locked account fails with "Too many attempts. Try again in 15 minutes." on both the form and the API (a `LockedException` maps to 429 in the API).
- Produces: `layout.html` fragments used by every page:
  - `layout :: head(title)`: loads Pico, `app.css`, htmx, `app.js`; `<meta name="htmx-config" content='{"includeIndicatorStyles":false}'>`; a CSRF `<meta name="_csrf">` and `<meta name="_csrf_header">`.
  - `layout :: nav`: links to Applications, Dashboard, Resumes, API docs; the user's email; a logout form.
  - `layout :: flash`: shows the `message` / `error` flash attributes.
- Produces: `app.js`. On `htmx:configRequest`, add the CSRF header from the meta tags. This is the only custom JS needed in M1, besides Task 16's charts.
- Produces pages:
  - `GET /login` shows the email/password form, the `?error` / `?logout` / locked messages, and the free-host wake-up notice ("Free hosting: the first load can take up to a minute.").
  - `GET /register` and `POST /register`: email, password, timezone (select of common US zones plus "Other" text field; default `America/New_York`). On success, log in (authenticate, change the session id, and save the context with `HttpSessionSecurityContextRepository.saveContext(...)`, because setting `SecurityContextHolder` alone isn't persisted in Security 7), then redirect to `/applications`. When registration is disabled, `GET`/`POST` return 404.
  - `GET /` → redirect `/applications`.

- [ ] **Step 1: Write the failing tests**

```java
class LoginAttemptServiceTest {  // unit, mutable test clock
    @Test void locksAfterFiveFailuresWithinFifteenMinutes() { /* 4 failures -> not locked; 5th -> locked */ }
    @Test void unlocksAfterFifteenMinutes() { /* advance clock 15m+1s -> not locked */ }
    @Test void oldFailuresOutsideWindowDoNotCount() { /* 3 failures, advance 16m, 2 failures -> not locked */ }
    @Test void successClearsFailures() {}
}

@IntegrationTest
class WebAuthTest {
    @Test void loginPageRendersWithWakeNotice() { /* GET /login 200, contains "first load can take up to a minute" */ }
    @Test void formLoginSuccessRedirectsToApplications() { /* POST /login with csrf -> 302 /applications */ }
    @Test void formLoginWithoutCsrfIsRejected() { /* 403 */ }
    @Test void unauthenticatedPageRedirectsToLogin() { /* GET /applications -> 302 /login */ }
    @Test void unauthenticatedHtmxRequestGets401WithHxRedirect() {
        // GET /applications with header HX-Request: true -> 401, header HX-Redirect "/login", body does not contain "<form"
    }
    @Test void sixthAttemptIsLockedEvenWithCorrectPassword() { /* 5 wrong, then right -> /login?error, locked message shown */ }
    @Test void cspHeaderOnPagesButNotOnSwagger() { /* /login has Content-Security-Policy; /swagger-ui/index.html does not */ }
    @Test void registerPageCreatesUserAndLogsIn() { /* follow-up GET /applications with the returned session -> 200 */ }
    @Test void apiLoginIsLockedAfterFiveFailures() { /* 5 bad API logins, then correct one -> 429 */ }
    @Test void registerReturns404WhenDisabled() { /* @Nested + @TestPropertySource */ }
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement**, including downloading the three vendor files at the exact versions and checking each file's size is reasonable and its header comment shows the right version.
- [ ] **Step 4: Run them.** Expected: PASS. `./gradlew test` all green.
- [ ] **Step 5: Manual check.** Run `./gradlew bootRun`, open `/register`, create an account, log in, log out. There must be no CSP errors in the browser console.
- [ ] **Step 6: Commit** with `feat: web login/registration, lockout, htmx-aware auth, CSP`.

---

### Task 6: Companies and contacts

**Files:**
- Create: `companies/Company.java`, `companies/Contact.java`, `companies/CompanyRepository.java`, `companies/ContactRepository.java`, `companies/CompanyService.java`, `companies/ContactService.java`, `companies/CompanyView.java`, `companies/ContactView.java`, `companies/CompanyApiController.java`, `companies/ContactApiController.java`
- Test: `companies/CompanyServiceTest.java`, `companies/CompanyApiTest.java`

**Interfaces:**
- Produces: `CompanyService`:
  - `findOrCreate(long userId, String name) -> Company` (trims and collapses inner whitespace; matches case-insensitively; returns the existing row). It runs inside the caller's transaction, so it must not rely on catching a unique violation (Postgres aborts the transaction). Use native `INSERT INTO companies (user_id, name) VALUES (?, ?) ON CONFLICT (user_id, lower(name)) DO NOTHING`, then select the row by `user_id` and `lower(name)`.
  - `list(long userId) -> List<CompanyView>` (alphabetical)
  - `get(long userId, long companyId) -> CompanyView`
  - `update(long userId, long companyId, CompanyUpdate update) -> CompanyView` (renaming to another existing name throws `ConflictException("A company named X already exists")`)
  - `requireOwned(long userId, long companyId) -> Company` (404 otherwise)
- Produces records:
  - `CompanyView(long id, String name, String domain, String website, long applicationCount)`
  - `CompanyUpdate(@NotBlank @Size(max=200) String name, @Size(max=253) String domain, @URL-ish http(s) @Size(max=2000) String website)`
- Produces: `ContactService`:
  - `list(long userId, long companyId) -> List<ContactView>`
  - `create(long userId, long companyId, ContactRequest req) -> ContactView`
  - `update(long userId, long contactId, ContactRequest req) -> ContactView`
  - `delete(long userId, long contactId)`
  - Ownership is checked through the company's `user_id`.
- Produces records: `ContactView(long id, long companyId, String name, String email, String role, String linkedinUrl)` and `ContactRequest(@NotBlank name, @Email email, role, http(s) linkedinUrl)`.
- Produces endpoints:
  - `GET /api/v1/companies`
  - `GET /api/v1/companies/{id}`
  - `PUT /api/v1/companies/{id}`
  - `GET /api/v1/companies/{id}/contacts`
  - `POST /api/v1/companies/{id}/contacts` → 201
  - `PUT /api/v1/contacts/{id}`
  - `DELETE /api/v1/contacts/{id}` → 204

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class CompanyServiceTest {
    @Test void findOrCreateIsCaseAndWhitespaceInsensitive() {
        var a = companies.findOrCreate(u.id(), "Stripe");
        var b = companies.findOrCreate(u.id(), "  stripe ");
        assertThat(b.getId()).isEqualTo(a.getId());
        assertThat(b.getName()).isEqualTo("Stripe");   // keeps the first spelling
    }
    @Test void renameToExistingNameIsConflict() {}
    @Test void otherUsersCompanyIsNotFound() { /* get(other.id(), company) -> NotFoundException */ }
    @Test void findOrCreateInsideOuterTransactionDoesNotAbortIt() { /* in TransactionTemplate: findOrCreate twice for the same name, then another query succeeds */ }
}

@IntegrationTest
class CompanyApiTest {
    @Test void contactCrudRoundTrip() {}
    @Test void otherUsersCompanyIs404ForGetPutAndContactList() {}
    @Test void cannotAddContactToAnotherUsersCompany() { /* POST -> 404, no row inserted */ }
    @Test void cannotEditOrDeleteAnotherUsersContact() { /* PUT/DELETE -> 404, row unchanged */ }
    @Test void invalidContactEmailIs400WithFieldError() { /* errors[0].field == "email" */ }
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: companies and contacts with per-user isolation`.

---

### Task 7: Resumes

**Files:**
- Create: `resumes/Resume.java`, `resumes/ResumeRepository.java`, `resumes/ResumeService.java`, `resumes/ResumeView.java`, `resumes/ResumeRequest.java`, `resumes/ResumeApiController.java`
- Test: `resumes/ResumeApiTest.java`

**Interfaces:**
- Produces: `ResumeService`:
  - `list(long userId) -> List<ResumeView>`
  - `create(long userId, ResumeRequest req) -> ResumeView` (duplicate label ignoring case → `ConflictException`)
  - `update(long userId, long id, ResumeRequest req) -> ResumeView`
  - `delete(long userId, long id)`
  - `requireOwned(long userId, long id) -> Resume`
- Produces records: `ResumeView(long id, String label, String fileUrl, long applicationCount)` and `ResumeRequest(@NotBlank @Size(max=100) String label, http(s) @Size(max=2000) String fileUrl)`. `fileUrl` is a link (e.g. Google Drive); file upload is out of scope for M1.
- Produces endpoints: `GET/POST /api/v1/resumes`, `PUT/DELETE /api/v1/resumes/{id}`.

- [ ] **Step 1: Write the failing tests**
  - `resumeCrudRoundTrip`
  - `duplicateLabelIs409`
  - `otherUsersResumeIs404OnUpdateAndDelete`
  - `nonHttpFileUrlIs400` (e.g. `javascript:alert(1)`)
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: resumes`.

---

### Task 8: Applications: create, read, update, delete

**Files:**
- Create: `applications/ApplicationStatus.java`, `applications/FoundVia.java`, `applications/SalaryPeriod.java`, `applications/ChangedBy.java`, `applications/JobApplication.java`, `applications/StatusHistoryEntry.java`, `applications/JobApplicationRepository.java`, `applications/StatusHistoryRepository.java`, `applications/JobApplicationService.java`, `applications/ApplicationDetails.java`, `applications/CreateApplicationCommand.java`, `applications/UpdateApplicationCommand.java`, `applications/ApplicationApiController.java`
- Test: `applications/JobApplicationServiceTest.java`, `applications/ApplicationApiTest.java`

**Interfaces:**
- Consumes: `CompanyService.findOrCreate`, `ResumeService.requireOwned`, `Clock`.
- Produces enums:
  - `ApplicationStatus { SAVED, APPLIED, OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN }`
  - `FoundVia { LINKEDIN, INDEED, COMPANY_SITE, REFERRAL, RECRUITER, JOB_BOARD, OTHER }`
  - `SalaryPeriod { YEAR, HOUR }`
  - `ChangedBy { MANUAL, EMAIL, SCHEDULER, EXTENSION }`
- Produces entities: `JobApplication` (`@Version long version`; `search_vector` not mapped) and `StatusHistoryEntry` (immutable apart from `revertedById`).
- Produces: `record CreateApplicationCommand(String companyName, String title, String jobUrl, String location, FoundVia foundVia, Long resumeId, Integer salaryMin, Integer salaryMax, String salaryCurrency, SalaryPeriod salaryPeriod, String notes, String descriptionSnapshot, ApplicationStatus initialStatus, Instant initialStatusAt)`.
  - Bean Validation on the matching API request record: title 1–200, companyName 1–200, jobUrl http(s) ≤ 2000, location ≤ 200, salaries ≥ 0, currency `^[A-Z]{3}$`, notes ≤ 20 000, descriptionSnapshot ≤ 100 000.
- Produces: `record UpdateApplicationCommand(...)`, with the same fields minus `initialStatus` / `initialStatusAt`. **It has no status field.**
- Produces: `record ApplicationDetails(long id, long companyId, String companyName, Long resumeId, String resumeLabel, String title, String jobUrl, String location, FoundVia foundVia, ApplicationStatus status, Integer salaryMin, Integer salaryMax, String salaryCurrency, SalaryPeriod salaryPeriod, String notes, String descriptionSnapshot, Instant appliedAt, Instant lastStatusChangeAt, Instant createdAt, Instant updatedAt, long version)`.
- Produces: `JobApplicationService`:
  - `create(long userId, CreateApplicationCommand cmd) -> ApplicationDetails`
    - `initialStatus` defaults to `SAVED`; `initialStatusAt` defaults to now.
    - `initialStatusAt` later than now + 1 minute → `BadRequestException`.
    - Writes a history row `(old_status NULL, new_status = initialStatus, occurred_at = initialStatusAt, changed_by MANUAL)`.
    - Sets `last_status_change_at = initialStatusAt`, and `applied_at = initialStatusAt` if `initialStatus == APPLIED`, else null.
    - A duplicate `job_url` → `ConflictException("You already have an application for this job URL")`.
    - Salary min > max → `BadRequestException`.
    - Currency is uppercased.
    - **Blank optional strings become null** (job URL, location, notes, and so on), so two applications without a job URL don't collide on `UNIQUE (user_id, job_url)`.
  - `get(long userId, long id) -> ApplicationDetails`
  - `update(long userId, long id, UpdateApplicationCommand cmd) -> ApplicationDetails` (a changed company name re-runs `findOrCreate`)
  - `delete(long userId, long id)`
  - `requireOwned(long userId, long id) -> JobApplication` (404 otherwise)
- Produces endpoints:
  - `POST /api/v1/applications` → 201 + `Location`
  - `GET /api/v1/applications/{id}`
  - `PUT /api/v1/applications/{id}`. Unknown JSON properties such as `status` are **ignored, and the status doesn't change**. The test pins this.
  - `DELETE /api/v1/applications/{id}` → 204

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class JobApplicationServiceTest {
    @Test void createDefaultsToSavedAndWritesCreationHistoryRow() {
        var d = service.create(u.id(), cmd("Stripe", "Backend Engineer"));
        assertThat(d.status()).isEqualTo(SAVED);
        assertThat(history(d.id())).singleElement().satisfies(h -> {
            assertThat(h.getOldStatus()).isNull(); assertThat(h.getNewStatus()).isEqualTo(SAVED);
            assertThat(h.getChangedBy()).isEqualTo(MANUAL);
        });
    }
    @Test void createAsAppliedInThePastSetsAppliedAt() {
        Instant past = Instant.parse("2026-10-01T16:00:00Z");
        var d = service.create(u.id(), cmd(...).withInitial(APPLIED, past));
        assertThat(d.appliedAt()).isEqualTo(past); assertThat(d.lastStatusChangeAt()).isEqualTo(past);
    }
    @Test void createInTheFutureIsRejected() { /* now + 2 minutes -> BadRequestException */ }
    @Test void reusesCompanyIgnoringCase() {}
    @Test void duplicateJobUrlIsConflict() {}
    @Test void twoApplicationsWithBlankJobUrlAreAllowed() { /* jobUrl "" twice -> both saved with job_url NULL */ }
    @Test void otherUsersResumeIdIsNotFoundAndNothingIsSaved() { /* NotFoundException; count unchanged */ }
}

@IntegrationTest
class ApplicationApiTest {
    @Test void createGetUpdateDeleteRoundTrip() {}
    @Test void putIgnoresStatusField() { /* PUT {..., "status":"OFFER"} -> 200, status still SAVED, history size 1 */ }
    @Test void otherUsersApplicationIs404ForGetPutDelete() {}
    @Test void invalidBodyIs400WithFieldErrors() { /* blank title, salaryMin > salaryMax, jobUrl "ftp://x" */ }
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS. `ddl-auto=validate` passes against the real schema.
- [ ] **Step 5: Commit** with `feat: job applications CRUD with creation history row and backdating`.

---

### Task 9: Status machine, changes, undo, corrections, history

**Files:**
- Create: `applications/StatusTransitions.java`, `applications/ApplicationStatusService.java`, `applications/StatusChangeView.java`, `applications/StatusChangeRequest.java`, `applications/InvalidTransitionException.java`
- Modify: `applications/ApplicationApiController.java` (status endpoints)
- Test: `applications/StatusTransitionsTest.java`, `applications/ApplicationStatusServiceTest.java`, `applications/StatusApiTest.java`

**Interfaces:**
- Produces: `StatusTransitions.allowedFrom(ApplicationStatus from) -> Set<ApplicationStatus>` and `isAllowed(from, to) -> boolean`. The table is copied **exactly** from README "Stages and allowed transitions":
  - SAVED → APPLIED, WITHDRAWN
  - APPLIED → OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN
  - OA → INTERVIEW, REJECTED, GHOSTED, WITHDRAWN
  - INTERVIEW → OFFER, REJECTED, GHOSTED, WITHDRAWN
  - GHOSTED → OA, INTERVIEW, OFFER, REJECTED
  - OFFER → WITHDRAWN
  - REJECTED, WITHDRAWN → nothing
- Produces: `InvalidTransitionException extends ConflictException`, with message `"Can't move from OA to SAVED"`.
- Produces: `record StatusChangeView(long id, ApplicationStatus oldStatus, ApplicationStatus newStatus, Instant occurredAt, Instant recordedAt, ChangedBy changedBy, boolean correction, boolean undo, Long revertedById)`.
- Produces: `ApplicationStatusService`. All methods are `@Transactional`, run as the owner, and recompute derived fields before returning.
  - `changeStatus(long userId, long appId, ApplicationStatus to, Instant occurredAt, ApplicationStatus expectedCurrent) -> ApplicationDetails`
    - Manual only.
    - `expectedCurrent` is non-null and differs from the current status → `ConflictException("This application is now X. Reload and try again.")`.
    - Not allowed → `InvalidTransitionException`.
  - `applyAutomated(long userId, long appId, ApplicationStatus to, ChangedBy by, Instant occurredAt, Long inboundEmailId) -> Optional<StatusChangeView>`
    - `by != MANUAL` is required.
    - **Same status → `Optional.empty()`, nothing written.**
    - Not allowed → `InvalidTransitionException`.
  - `correctStatus(long userId, long appId, ApplicationStatus to, Instant occurredAt) -> ApplicationDetails`
    - Any status ≠ current. Row has `is_correction = true` and `changed_by = MANUAL`.
  - `undoLastChange(long userId, long appId) -> ApplicationDetails`
    - Target = the latest row (highest id) with `is_undo = false AND reverted_by_id IS NULL`.
    - If the target is the creation row (`old_status IS NULL`) or there is none → `ConflictException("Nothing to undo")`.
    - Inserts an undo row `(old = current, new = target.old_status, occurred_at = now, changed_by = MANUAL, is_undo = true)`, sets `target.reverted_by_id = undoRow.id`, and sets status to `target.old_status`.
  - `history(long userId, long appId) -> List<StatusChangeView>` (ascending by id)
- **occurredAt rules** (change, automated and correction): null → now. It must be ≤ now + 1 minute, and ≥ the `occurred_at` of the latest **effective** row. Otherwise `BadRequestException("The date can't be earlier than the previous change (Oct 1, 2026)")`.
- **Effective row** (used here and in Task 12): `is_undo = false AND reverted_by_id IS NULL`.
- **Derived fields** after every operation:
  - `applied_at` = min `occurred_at` of effective rows with `new_status = 'APPLIED'` (null if none)
  - `last_status_change_at` = `occurred_at` of the row with the highest id
  - `updated_at` = now
  - The `@Version` increment gives optimistic locking.
- Produces endpoints:
  - `PATCH /api/v1/applications/{id}/status` with body `StatusChangeRequest(@NotNull ApplicationStatus status, Instant occurredAt, boolean correction, ApplicationStatus expectedStatus)`. When `correction` is true it calls `correctStatus`, else `changeStatus`. Returns 200 `ApplicationDetails`.
  - `POST /api/v1/applications/{id}/status/undo` → 200 `ApplicationDetails`
  - `GET /api/v1/applications/{id}/history` → 200 `List<StatusChangeView>`

- [ ] **Step 1: Write the failing tests**

```java
class StatusTransitionsTest {
    @ParameterizedTest @CsvSource({ "SAVED,APPLIED,true", "SAVED,OA,false", "APPLIED,GHOSTED,true",
        "GHOSTED,INTERVIEW,true", "GHOSTED,APPLIED,false", "OFFER,WITHDRAWN,true", "REJECTED,APPLIED,false",
        "WITHDRAWN,SAVED,false", "OA,OA,false" })
    void matchesReadmeTable(ApplicationStatus from, ApplicationStatus to, boolean allowed) {}
    @Test void terminalStatusesHaveNoMoves() {}
}

@IntegrationTest
class ApplicationStatusServiceTest {
    @Test void changeWritesHistoryAndUpdatesDerivedFields() { /* SAVED -> APPLIED at t; appliedAt == t */ }
    @Test void disallowedMoveThrowsAndWritesNothing() {}
    @Test void staleExpectedStatusIsConflict() {   // two tabs: both saw APPLIED
        status.changeStatus(u.id(), app, OA, null, APPLIED);
        assertThatThrownBy(() -> status.changeStatus(u.id(), app, REJECTED, null, APPLIED))
            .isInstanceOf(ConflictException.class);
        assertThat(status.history(u.id(), app)).hasSize(3);  // creation, APPLIED, OA
    }
    @Test void repeatedManualClickIsConflictNotDuplicateRow() { /* OA then OA -> InvalidTransitionException; still 1 OA row */ }
    @Test void automatedSameStatusIsNoOp() { /* app APPLIED; applyAutomated(APPLIED, EMAIL) -> empty; history size unchanged */ }
    @Test void automatedChangeRecordsChangedByAndEmailId() {}
    @Test void undoRevertsLatestEffectiveChange() {
        // SAVED->APPLIED->OA ; undo -> status APPLIED; OA row revertedById == undo row id; undo row isUndo
        // undo again -> SAVED; appliedAt becomes null
    }
    @Test void cannotUndoCreation() { /* fresh app -> ConflictException("Nothing to undo") */ }
    @Test void correctionAllowsAnyStatus() { /* REJECTED -> correction to INTERVIEW works; row isCorrection */ }
    @Test void occurredAtBeforePreviousChangeIsRejected() {}
    @Test void occurredAtSlightlyInFutureWithinOneMinuteIsAccepted() {}
}

@IntegrationTest
class StatusApiTest {
    @Test void patchInvalidMoveIs409ProblemDetail() {}
    @Test void undoEndpointWorks() {}
    @Test void historyOfOtherUsersApplicationIs404() {}
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS. Full suite green.
- [ ] **Step 5: Commit** with `feat: status state machine with undo, corrections, and history`.

---

### Task 10: Search and list

**Files:**
- Create: `applications/ApplicationQueryRepository.java`, `applications/ApplicationSearch.java`, `applications/ApplicationSort.java`, `applications/ApplicationSummary.java`, `applications/ApplicationPage.java`
- Modify: `applications/ApplicationApiController.java` (`GET /api/v1/applications`)
- Test: `applications/ApplicationQueryRepositoryTest.java`

**Interfaces:**
- Produces:
  - `ApplicationSort { RECENT_ACTIVITY, APPLIED_DATE, COMPANY }`. Default is `RECENT_ACTIVITY`.
    - RECENT_ACTIVITY: `last_status_change_at DESC, id DESC`
    - APPLIED_DATE: `applied_at DESC NULLS LAST, id DESC`
    - COMPANY: `lower(c.name) ASC, a.created_at DESC, a.id DESC`
  - `record ApplicationSearch(Set<ApplicationStatus> statuses, String q, ApplicationSort sort, int page, int size)`. Size defaults to 25 and is clamped to 1..100; page ≥ 0.
  - `record ApplicationSummary(long id, String companyName, String title, ApplicationStatus status, String location, Instant appliedAt, Instant lastStatusChangeAt, String resumeLabel)`
  - `record ApplicationPage(List<ApplicationSummary> items, int page, int size, long total)`
  - `ApplicationQueryRepository.search(long userId, ApplicationSearch s) -> ApplicationPage`. Uses `JdbcClient`.
  - `ApplicationQueryRepository.countByStatus(long userId) -> Map<ApplicationStatus, Long>`. Every status is present, zeros included.
- **Matching rule when `q` isn't blank:** `a.search_vector @@ websearch_to_tsquery('english', :q) OR c.name ILIKE :like ESCAPE '\' OR a.title ILIKE :like ESCAPE '\'`, where `:like = '%' + escape(q.trim()) + '%'`. `escape` prefixes `\`, `%` and `_` with `\`.
- Endpoint: `GET /api/v1/applications?status=APPLIED&status=OA&q=&sort=&page=&size=`.

- [ ] **Step 1: Write the failing tests**
  - `filtersByMultipleStatuses`
  - `companyNameMatchIsPartialAndCaseInsensitive`: `"strip"` finds Stripe.
  - `notesMatchUsesStemming`: notes "interviewing with the platform team", q `"interview"` finds it.
  - `percentAndUnderscoreAreLiteral`: q `"100%"` matches only the app titled "100% Remote Engineer", not every app.
  - `neverReturnsOtherUsersApplications`
  - `sortsAndPaginates`: 3 apps, size 2 → total 3, page 1 has 1 item, ordering per the sort rules.
  - `countByStatusIncludesZeros`
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: application search with full-text and filters`.

---

### Task 11: Interviews

**Files:**
- Create: `interviews/InterviewType.java`, `interviews/Interview.java`, `interviews/InterviewRepository.java`, `interviews/InterviewService.java`, `interviews/InterviewView.java`, `interviews/InterviewRequest.java`, `interviews/InterviewApiController.java`
- Test: `interviews/InterviewApiTest.java`

**Interfaces:**
- Consumes: `JobApplicationService.requireOwned`.
- Produces: `InterviewType { PHONE_SCREEN, TECHNICAL, BEHAVIORAL, ONSITE, FINAL, OTHER }`.
- Produces records:
  - `InterviewRequest(@NotNull Instant scheduledAt, @NotNull InterviewType type, @Size(max=20000) String notes)`
  - `InterviewView(long id, long applicationId, Instant scheduledAt, InterviewType type, String notes)`
- Produces: `InterviewService`:
  - `list(long userId, long appId) -> List<InterviewView>` (ascending by `scheduledAt`)
  - `create(long userId, long appId, InterviewRequest req) -> InterviewView`
  - `update(long userId, long interviewId, InterviewRequest req) -> InterviewView`
  - `delete(long userId, long interviewId)`
  - `upcoming(long userId, Instant from, int limit) -> List<InterviewView>` (for the dashboard)
- Endpoints: `GET/POST /api/v1/applications/{id}/interviews`, `PUT/DELETE /api/v1/interviews/{id}`.
- Adding an interview does **not** change status. Status changes stay explicit.

- [ ] **Step 1: Write the failing tests**
  - `interviewCrudRoundTrip`
  - `addingInterviewDoesNotChangeStatus`
  - `otherUsersApplicationOrInterviewIs404`
  - `missingTypeIs400`
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: interviews`.

---

### Task 12: Stats SQL and API

**Files:**
- Create: `stats/StatsRepository.java`, `stats/StatsService.java`, `stats/FunnelStats.java`, `stats/ResumePerformance.java`, `stats/ResponseTimeStats.java`, `stats/WeeklyActivity.java`, `stats/StatsApiController.java`
- Test: `stats/StatsRepositoryTest.java`, `stats/StatsApiTest.java`

**Interfaces:**
- Produces records:
  - `FunnelStats(long applied, long oa, long interview, long offer, Map<ApplicationStatus, Long> currentByStatus)`
  - `ResumePerformance(Long resumeId, String label, long applied, long callbacks, double callbackRate)`. Label is `"No resume"` when `resumeId` is null; the list is ordered by `applied` desc, then label.
  - `ResponseTimeStats(long responded, long awaiting, Double averageDays, Double medianDays)`. Days are rounded to 1 decimal; null when `responded == 0`.
  - `WeeklyActivity(LocalDate weekStart, long applied, long responses)`
- Produces: `StatsRepository`, which uses `JdbcClient` with hand-written SQL only:
  - `funnel(long userId) -> FunnelStats`
  - `resumePerformance(long userId) -> List<ResumePerformance>`
  - `responseTime(long userId) -> ResponseTimeStats`
  - `weekly(long userId, ZoneId zone, LocalDate fromWeekStart, LocalDate toWeekStart) -> List<WeeklyActivity>`. One entry per week, gaps filled with zeros via `generate_series`; weeks start Monday in `zone`.
- Produces: `StatsService`, with the same methods taking only `userId`. It gets `zone` from `UserService.timezoneOf`. `weekly(userId, int weeks)` covers the last `weeks` weeks ending with the current week (today from `Clock` in the user's zone).
- Endpoints: `GET /api/v1/stats/funnel`, `/resume-performance`, `/response-time`, `/weekly?weeks=12` (1–52, else 400).
- **Definitions.** These are the spec values; the SQL must implement exactly these.
  - *Effective row*: `NOT is_undo AND reverted_by_id IS NULL`.
  - *Reached APPLIED*: has an effective row with `new_status IN (APPLIED, OA, INTERVIEW, OFFER, REJECTED, GHOSTED)`.
  - *Reached OA*: has an effective row with `new_status IN (OA, INTERVIEW, OFFER)`.
  - *Reached INTERVIEW*: `new_status IN (INTERVIEW, OFFER)`.
  - *Reached OFFER*: `new_status = OFFER`.
  - *Callback* = reached OA. `callbackRate` = callbacks / applied (0.0 when applied = 0).
  - *Applied time* = min `occurred_at` of effective rows with `new_status = APPLIED`.
  - *First response* = min `occurred_at` of effective rows after the applied time where `changed_by <> 'SCHEDULER'` and `new_status NOT IN (APPLIED, GHOSTED, WITHDRAWN)`.
  - *Responded* = apps with both an applied time and a first response. Days = `extract(epoch from first_response - applied_time) / 86400`. The median uses `percentile_cont(0.5)`.
  - *Awaiting* = apps whose current `applications.status = 'APPLIED'`.
  - *Weekly applied* = apps whose applied time falls in the week. *Weekly responses* = apps whose first response falls in the week. Both are bucketed by `date_trunc('week', ts AT TIME ZONE :zone)`.

- [ ] **Step 1: Write the failing tests** using this exact fixture, built with the services from Tasks 8 and 9. User zone `America/New_York`. Fix `T0 = 2026-09-07T14:00:00Z` (Monday); `d(n) = T0 + n days`.

| App | Resume | History (in order) |
|---|---|---|
| A | R1 | created APPLIED @T0 → OA @d3 → INTERVIEW @d10 → OFFER @d20 |
| B | R1 | created APPLIED @d1 → REJECTED @d6 |
| C | R2 | created APPLIED @d2 → GHOSTED @d34 (`applyAutomated`, SCHEDULER) |
| D | R2 | created APPLIED @d2 |
| E | none | created SAVED @T0 |
| F | none | created APPLIED @T0 → OA @d2 → undo |

```java
@Test void funnel() {
    assertThat(repo.funnel(u.id())).isEqualTo(new FunnelStats(5, 1, 1, 1,
        Map.of(SAVED,1L, APPLIED,2L, OA,0L, INTERVIEW,0L, OFFER,1L, REJECTED,1L, GHOSTED,1L, WITHDRAWN,0L)));
}
@Test void resumePerformance() {
    // [R1: applied 2, callbacks 1, 0.5], [R2: applied 2, callbacks 0, 0.0], [No resume: applied 1, callbacks 0, 0.0]
}
@Test void responseTime() {
    // responded 2 (A: 3.0 days, B: 5.0 days), awaiting 2 (D, F), average 4.0, median 4.0
}
@Test void weekly() {
    // weekly(u.id(), NY, 2026-09-07, 2026-09-21) -> [ (09-07, applied 5, responses 2), (09-14, 0, 0), (09-21, 0, 0) ]
}
@Test void weeklyBucketsByUserTimezoneNotUtc() {
    // separate user, app APPLIED @2026-09-14T03:30:00Z (Sun 23:30 in New York)
    // -> counted in week 2026-09-07, not 2026-09-14
}
@Test void emptyUserHasZerosAndNullAverages() {}
@Test void otherUsersDataNeverCounted() { /* second user with apps; first user's stats unchanged */ }
```
In `StatsApiTest`, add `weeksOutOfRangeIs400` and `endpointsReturnJson` (shape check only).

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement** the SQL. Use CTEs: `effective`, `applied_time`, `first_response`.
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: funnel, resume performance, response time, weekly stats in SQL`.

---

### Task 13: Applications list page

**Files:**
- Create: `applications/ApplicationPageController.java`, `templates/applications/list.html`, `common/PageExceptionHandler.java`, `templates/error.html`
- Modify: `static/css/app.css`
- Test: `applications/ApplicationListPageTest.java`

**Interfaces:**
- Consumes: `ApplicationQueryRepository.search` / `countByStatus`, `@CurrentUserId`.
- Produces: `GET /applications` with query params identical to the API (`status` repeatable, `q`, `sort`, `page`).
  - Full page = layout + filter bar + status chips with counts + results table + pagination + an "Add application" button.
  - If the request has `HX-Request: true`, return only the fragment `applications/list :: results`.
- Filter bar uses htmx:
  - The form has `hx-get="/applications" hx-target="#results" hx-push-url="true"`.
  - The `q` input triggers on `input changed delay:300ms`; the selects trigger on `change`.
  - It still works without JS, as a plain GET form.
- Table columns: Company, Title, Status (colored badge), Applied, Last activity (relative, e.g. "3 days ago", with the exact date in `title`), Resume. Each row links to `/applications/{id}`.
- Empty state: "No applications yet" plus an add button. A different message when filters match nothing.
- Produces: `PageExceptionHandler` (`@ControllerAdvice(annotations = Controller.class)`). `NotFoundException` renders `error.html` with 404 and the message "Not found".
- Dates are displayed in the user's timezone (add `userZone` to the model via `@ModelAttribute` in a small `@ControllerAdvice`, or have the controller resolve it once).

- [ ] **Step 1: Write the failing tests**
  - `rendersOwnApplicationsOnly`
  - `statusFilterAndSearchWork`
  - `htmxRequestReturnsFragmentWithoutLayout`: response has no `<html`, but has `id="results"`.
  - `htmlInCompanyNameIsEscaped`: company `<script>alert(1)</script>` appears as `&lt;script&gt;`.
  - `emptyStateShown`
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Manual check** with `bootRun`. Typing in search updates results without a reload, the browser back button restores filters, and the console shows no CSP errors.
- [ ] **Step 6: Commit** with `feat: applications list page with htmx filters`.

---

### Task 14: Add, edit and delete forms

**Files:**
- Create: `applications/ApplicationForm.java`, `common/PageFormAdvice.java`, `templates/applications/form.html`, `templates/applications/detail.html` (minimal: header fields only; Task 15 fills it in)
- Modify: `applications/ApplicationPageController.java`, `static/css/app.css`
- Test: `applications/ApplicationFormPageTest.java`

**Interfaces:**
- Consumes: `JobApplicationService`, `CompanyService.list`, `ResumeService.list`, `UserService.timezoneOf`, `Clock`.
- Produces: `PageFormAdvice` (`@ControllerAdvice(annotations = Controller.class)`) with an `@InitBinder` registering `StringTrimmerEditor(true)`, so blank form fields bind as null.
- Produces: `ApplicationForm`, a mutable form bean with Bean Validation, matching `CreateApplicationCommand` plus `String statusDate`.
  - `statusDate` uses ISO `yyyy-MM-dd` and is interpreted in the user's zone.
  - **Today → now. A past date → 12:00 noon local time. A future date → field error "Can't be in the future".**
  - Methods `toCreateCommand(ZoneId zone, Clock clock)` and `toUpdateCommand()`.
- Routes:
  - `GET /applications/new`: form with a company `<datalist>` of existing companies, resume select, starting status select (all statuses, default SAVED) and "Status date" (default today).
  - `POST /applications`: on success redirect to `/applications/{id}` with flash "Application added". On validation or conflict errors, re-render the form with field errors; a duplicate job URL shows as an error on the `jobUrl` field.
  - `GET /applications/{id}/edit` and `POST /applications/{id}`: edit; same form without the status fields.
  - `POST /applications/{id}/delete`:
    - The delete button uses `hx-post` + `hx-confirm="Delete this application and its history? This can't be undone."`.
    - When `HX-Request` is present, respond 200 with header `HX-Redirect: /applications`. Otherwise 302 to `/applications`. Flash "Application deleted" either way.
- The minimal `detail.html` shows company, title, status and the Edit/Delete buttons, so redirects land somewhere real.

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class ApplicationFormPageTest {
    @Test void createWithStatusDateTodayIsNotRejectedAsFuture() {
        // POST /applications statusDate=<today in NY> initialStatus=APPLIED -> 302 to /applications/{id}
    }
    @Test void pastStatusDateBecomesNoonLocal() { /* 2026-10-01 -> appliedAt == 2026-10-01T16:00:00Z (EDT) */ }
    @Test void futureStatusDateShowsFieldError() {}
    @Test void duplicateJobUrlShowsFieldErrorNot500() {}
    @Test void doubleSubmitOfSameJobUrlCreatesOneApplication() { /* POST twice -> 1 row, second shows the error */ }
    @Test void twoApplicationsWithEmptyJobUrlFieldAreAllowed() { /* jobUrl= twice -> 2 rows */ }
    @Test void otherUsersResumeIdInFormIs404() {}
    @Test void editDoesNotChangeStatus() {}
    @Test void htmxDeleteReturnsHxRedirect() { /* HX-Request: true -> 200, HX-Redirect "/applications", row gone */ }
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: add, edit, and delete application forms`.

---

### Task 15: Detail page, status panel, timeline, interviews, contacts

**Files:**
- Modify: `templates/applications/detail.html`, `applications/ApplicationPageController.java`, `static/css/app.css`
- Test: `applications/ApplicationDetailPageTest.java`

**Interfaces:**
- Consumes: `JobApplicationService`, `ApplicationStatusService`, `StatusTransitions`, `InterviewService`, `ContactService`, `ApplicationForm`'s date rule (Task 14; reuse it, don't copy it).
- Routes:
  - `GET /applications/{id}`: full detail page.
  - `POST /applications/{id}/status`, fields `status`, `expectedStatus`, optional `statusDate`.
  - `POST /applications/{id}/status/undo`.
  - `POST /applications/{id}/status/correct`, fields `status` and optional `statusDate`.
  - All three status routes: when `HX-Request` is present, return the fragment `applications/detail :: status-panel`, with any error shown inside the panel. Otherwise redirect to the detail page with a flash.
  - `POST /applications/{id}/interviews` and `POST /interviews/{id}/delete` (hidden field `applicationId`).
  - `POST /companies/{companyId}/contacts` and `POST /contacts/{id}/delete`, both with hidden field `applicationId`. The owner check uses the company/contact, never `applicationId` alone.
  - All four redirect to `/applications/{applicationId}`.
- Detail page layout:
  - **Header:** company, title, a status badge, external job link (`rel="noopener noreferrer" target="_blank"`), Edit and Delete.
  - **Status panel** (fragment `status-panel`):
    - one button per `StatusTransitions.allowedFrom(current)`, each posting `expectedStatus = current`;
    - an optional date input ("When did this happen?", default today);
    - a collapsed "Fix status…" `<details>` holding the correction form.
  - **Timeline** (inside `status-panel`): every history row, newest first, with date, `old → new`, and a "by email / by scheduler" tag for non-MANUAL rows. Reverted rows are struck through with "undone". Undo rows show "Undo"; corrections show "Corrected". The latest effective, non-creation row has an "Undo" button.
  - **Interviews:** list plus an add form (datetime-local in the user's zone, type, notes).
  - **Contacts:** the company's contacts plus an add form.
  - **Details:** location, salary (e.g. `$150,000–$180,000 / year`), found via, resume, notes (with line breaks preserved via CSS `white-space: pre-wrap`, **not** `th:utext`), and the description in a collapsed `<details>`.

- [ ] **Step 1: Write the failing tests**

```java
@IntegrationTest
class ApplicationDetailPageTest {
    @Test void showsOnlyAllowedTransitionButtons() { /* APPLIED -> buttons OA, INTERVIEW, OFFER, REJECTED, GHOSTED, WITHDRAWN; no SAVED */ }
    @Test void htmxStatusChangeReturnsStatusPanelFragment() {}
    @Test void staleExpectedStatusShowsErrorInPanel() { /* expectedStatus=SAVED while APPLIED -> 409 message in fragment */ }
    @Test void undoButtonOnlyOnLatestEffectiveChange() {}
    @Test void otherUsersApplicationIs404Page() {}
    @Test void statusPostWithoutCsrfIs403() {}
    @Test void notesWithHtmlAreEscapedAndNewlinesKept() {}
    @Test void addContactRedirectsBackToApplication() {}
    @Test void cannotAddInterviewOrContactForAnotherUser() { /* 404, nothing inserted */ }
}
```

- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS. Full suite green.
- [ ] **Step 5: Manual check** with `bootRun`, going add → change status → undo → fix status → add interview → add contact → delete. Status changes update without a full reload, and the console shows no CSP errors.
- [ ] **Step 6: Commit** with `feat: application detail page with status controls, timeline, interviews, contacts`.

---

### Task 16: Dashboard and resumes pages

**Files:**
- Create: `stats/DashboardPageController.java`, `templates/dashboard.html`, `resumes/ResumePageController.java`, `templates/resumes.html`, `static/js/dashboard.js`
- Modify: `static/css/app.css`
- Test: `stats/DashboardPageTest.java`, `resumes/ResumePageTest.java`

**Interfaces:**
- Consumes: `StatsService`, `InterviewService.upcoming`, `ResumeService`, a Jackson 3 `JsonMapper` bean.
- Produces: `GET /dashboard`:
  - **Four stat cards:** Applied (funnel.applied), Response rate (responded ÷ applied, as %, "—" if applied = 0), Avg. reply time ("4.0 days" or "—"), Waiting (awaiting).
  - **Funnel chart:** horizontal bar of Applied → OA → Interview → Offer.
  - **Weekly chart:** last 12 weeks, two series (applied, responses).
  - **Resume performance table.**
  - **Upcoming interviews:** the next 5, linked to their applications.
  - **Empty state** when applied = 0: "Add your first application to see stats".
- Chart data is rendered as `<div id="dashboard-charts" th:data-funnel="${funnelJson}" th:data-weekly="${weeklyJson}">`. JSON comes from the `JsonMapper`, with `<canvas>` children. `dashboard.js` (loaded only on this page, `defer`) reads `dataset`, calls `JSON.parse`, and draws with Chart.js. **No inline scripts.**
- Produces: `GET /resumes` lists resumes with application counts and an add form (label, link). `POST /resumes` redirects back with a flash; a duplicate label shows a form error. `POST /resumes/{id}/delete` uses `hx-post` + `hx-confirm` and returns `HX-Redirect: /resumes` for htmx requests (302 otherwise), the same pattern as Task 14's delete.

- [ ] **Step 1: Write the failing tests**
  - `dashboardShowsCardsFromStats`: fixture of 2 applied and 1 responded → contains "50%".
  - `chartDataIsInDataAttributesAsJson`: the `data-funnel` attribute value parses as JSON with 4 numbers.
  - `emptyDashboardShowsEmptyState`
  - `resumesPageCrud`
  - `duplicateResumeLabelShowsError`
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Manual check** with `bootRun`. Charts render in light and dark mode, and the console shows no CSP errors.
- [ ] **Step 6: Commit** with `feat: dashboard with charts and resumes page`.

---

### Task 17: Triggered background jobs

**Files:**
- Create: `src/main/resources/db/migration/V2__job_runs.sql`, `jobs/TriggeredJob.java`, `jobs/JobRunResult.java`, `jobs/JobRunRepository.java`, `jobs/JobRunner.java`, `jobs/JobTokenFilter.java`, `jobs/JobTriggerController.java`, `jobs/JobAlreadyRunningException.java`, `.github/workflows/jobs.yml`
- Modify: `auth/SecurityConfig.java` (add `@Order(1) internalChain`)
- Test: `jobs/JobTriggerTest.java`

**Interfaces:**
- Produces: `V2__job_runs.sql`:

```sql
CREATE TABLE job_runs (
  id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  job_name text NOT NULL,
  started_at timestamptz NOT NULL,
  finished_at timestamptz,
  status text NOT NULL CHECK (status IN ('RUNNING','SUCCEEDED','FAILED')),
  items_processed integer,
  error text
);
CREATE UNIQUE INDEX job_runs_one_running_uq ON job_runs (job_name) WHERE status = 'RUNNING';
CREATE INDEX job_runs_name_started_idx ON job_runs (job_name, started_at DESC);
```

- Produces: `interface TriggeredJob { String name(); int run(); }`. Each job is a Spring bean; `run()` returns the number of items processed. Later milestones add jobs only by adding beans. **The local `@Scheduled` profile from the design is deferred to M2**, when there's a job worth running locally (the email check). M1 jobs are triggered manually with curl when needed.
- Produces: `record JobRunResult(String job, String status, int itemsProcessed, long durationMs)`.
- Produces: `JobRunner.run(String name) -> JobRunResult`. Steps:
  1. Unknown name → `NotFoundException("Job")`.
  2. Mark `RUNNING` rows of this job older than 30 minutes as `FAILED` with error `"abandoned"`.
  3. Insert a `RUNNING` row. A unique violation → `JobAlreadyRunningException extends ConflictException`.
  4. Run the job **outside** that insert's transaction. `JobRunner` itself is **not** `@Transactional`; the insert and each status update use their own `TransactionTemplate`, so a FAILED update isn't rolled back with the failing job.
  5. Update the row to `SUCCEEDED` with `items_processed`, or to `FAILED` with the exception message (truncated to 2000 chars), then rethrow.
- Produces: `JobRunRepository.lastSuccess(String name) -> Optional<Instant>` (finished_at of the latest SUCCEEDED run), for later catch-up jobs.
- Produces: `internalChain`:
  - `@Order(1)`, `securityMatcher("/internal/**")`, stateless, CSRF disabled.
  - `JobTokenFilter` compares the `X-Job-Token` header with `app.jobs.token` using `MessageDigest.isEqual`. If the configured token is blank, **every** request is rejected. A mismatch → 401 ProblemDetail.
- Produces: `POST /internal/jobs/{name}`:
  - 200 `JobRunResult`
  - 404 unknown job
  - 409 already running
  - 500 when the job threw (status FAILED is recorded), so the GitHub Action run shows as failed
- Produces: `.github/workflows/jobs.yml`:
  - Triggers: `schedule: - cron: "0 8 * * *"` (daily ~3–4 am Eastern), and `workflow_dispatch` with input `job` (default `demo-reset`).
  - One job step, guarded by `if: ${{ vars.APP_URL != '' }}`, with `env: JOB: ${{ inputs.job || 'demo-reset' }}`:
    `curl --fail-with-body --retry 5 --retry-delay 20 --retry-all-errors --max-time 120 -X POST -H "X-Job-Token: ${{ secrets.JOBS_TOKEN }}" "${{ vars.APP_URL }}/internal/jobs/${JOB}"`
  - The schedule calls `demo-reset`. Add a comment noting M2 adds a `*/30 * * * *` email-check entry.

- [ ] **Step 1: Write the failing tests** (test-only jobs registered in a `@TestConfiguration`: `CountingJob "test-count"` returns 3; `FailingJob "test-fail"` throws; `BlockingJob "test-block"` waits on a latch)
  - `missingOrWrongTokenIs401`
  - `blankConfiguredTokenRejectsEverything` (`@Nested` + `@TestPropertySource(properties="app.jobs.token=")`)
  - `runsJobAndRecordsSuccess`: 200 `{job:"test-count", status:"SUCCEEDED", itemsProcessed:3}`, and the `job_runs` row is SUCCEEDED.
  - `unknownJobIs404`
  - `failingJobIs500AndRecordedFailed`
  - `concurrentRunIs409`: start test-block on another thread, POST again → 409, then release the latch.
  - `staleRunningRowIsAbandonedThenRuns`: insert a RUNNING row started 31 minutes ago → POST → 200; the old row is FAILED "abandoned".
  - `internalPathsDoNotAcceptSessionOrJwt`: a valid user JWT without the token → 401.
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS. Run `actionlint` if available on `.github/workflows/*.yml`; otherwise run `python3 -c "import yaml,sys; yaml.safe_load(open(sys.argv[1]))" .github/workflows/jobs.yml` to check it parses.
- [ ] **Step 5: Commit** with `feat: token-protected triggered jobs with run tracking and GitHub Actions schedule`.

---

### Task 18: Demo account

**Files:**
- Create: `demo/DemoDataService.java`, `demo/DemoResetJob.java`, `demo/DemoAccountInitializer.java`
- Modify: `templates/auth/login.html` (demo credentials box when `app.demo.enabled`), `auth/AuthPageController.java` (model attributes)
- Test: `demo/DemoDataServiceTest.java`, `demo/DemoLoginTest.java`

**Interfaces:**
- Consumes: `UserService.createDemoUser`, `JobApplicationService`, `ApplicationStatusService`, `ResumeService`, `InterviewService`, `ContactService`, `Clock`, `TriggeredJob`.
- Produces: `DemoDataService.reset() -> int`. In one transaction it:
  1. Finds the demo user (creating it if missing).
  2. Deletes its applications, then companies and resumes, with **bulk JPQL/SQL deletes in that order**, then calls `entityManager.clear()`. Not entity-by-entity `remove()`, because Hibernate flushes inserts before deletes and the re-seeded names would hit the unique indexes.
  3. Re-seeds and returns the number of applications created.
- Seed content (fictional companies and people only):
  - 2 resumes ("Backend v1", "Backend v2"), 8 companies, **24 applications** spread over the last 10 weeks relative to `Clock`.
  - Every status is represented at least once, including an OFFER, a SCHEDULER-made GHOSTED, one undone change and one correction.
  - 3 interviews (at least 1 in the future) and 2 contacts.
  - Notes are realistic; no real people's names.
- Produces: `DemoResetJob implements TriggeredJob`, `name() = "demo-reset"`, which calls `reset()` when `app.demo.enabled`, else returns 0.
- Produces: `DemoAccountInitializer` (`ApplicationRunner`). When `app.demo.enabled` and the demo user doesn't exist, it calls `reset()`.
- Login page: when demo is enabled, it shows "Try the demo: demo@example.com / <password>" with the values from config.

- [ ] **Step 1: Write the failing tests**
  - `resetIsIdempotent`: run twice → same application count (24) and same per-status counts.
  - `seedCoversEveryStatusAndAutomationMarkers`: every `ApplicationStatus` has at least 1 application; at least one SCHEDULER row, one undo row and one correction row.
  - `demoStatsAreNonTrivial`: `funnel.applied >= 15`, `responseTime.responded >= 3`.
  - `resetDoesNotTouchOtherUsers`
  - `demoUserIsFlagged`: `is_demo` is true.
  - `loginPageShowsDemoCredentialsOnlyWhenEnabled` (`@Nested` with the property on/off)
  - `demoResetJobRunsThroughEndpoint`
- [ ] **Step 2: Run them.** Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run them.** Expected: PASS.
- [ ] **Step 5: Commit** with `feat: seeded demo account with nightly reset job`.

---

### Task 19: Container, Render config, production profile, docs

**Files:**
- Create: `Dockerfile`, `.dockerignore`, `render.yaml`, `src/main/resources/application-prod.yml`, `docs/deploy.md`
- Modify: `README.md` ("Live demo" placeholder section; "Run locally" stays)

**Interfaces:**
- Produces: `application-prod.yml`:
  - `app.registration.enabled: ${APP_REGISTRATION_ENABLED:false}`
  - `app.demo.enabled: ${APP_DEMO_ENABLED:true}`
  - `app.jwt.secret: ${APP_JWT_SECRET}` and `app.jobs.token: ${APP_JOBS_TOKEN}` (no defaults)
  - `app.demo.password: ${APP_DEMO_PASSWORD:demo-tracker-2026}`
  - `spring.datasource.hikari.maximum-pool-size: 4`
  - `spring.datasource.hikari.connection-timeout: 20000`
  - `server.forward-headers-strategy: framework`
  - `server.servlet.session.cookie.secure: true`
  - `spring.docker.compose.enabled: false`
- Produces: `Dockerfile` (multi-stage):
  - Build stage: `eclipse-temurin:25-jdk`, `./gradlew bootJar -x test --no-daemon`.
  - Run stage: `eclipse-temurin:25-jre`, non-root user, `EXPOSE 8080`.
  - Entrypoint: `java $JAVA_OPTS -jar app.jar`, with `ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC -Xss512k -XX:ReservedCodeCacheSize=64m -XX:MaxMetaspaceSize=160m -XX:TieredStopAtLevel=1 -Dspring.profiles.active=prod"`.
  - Cache the Gradle dependency resolution in its own layer.
- Produces: `render.yaml`:
  - One `web` service: `runtime: docker`, `plan: free`, `healthCheckPath: /actuator/health/readiness`, `autoDeployTrigger: checksPass` (if the Blueprint validator rejects that key, use `autoDeploy: true` and note it in `docs/deploy.md`).
  - `envVars`: `SPRING_DATASOURCE_URL` / `USERNAME` / `PASSWORD` (`sync: false`), `APP_JWT_SECRET` (`generateValue: true`), `APP_JOBS_TOKEN` (`sync: false`), `APP_DEMO_ENABLED=true`, `APP_REGISTRATION_ENABLED=false`.
  - **No database** in the Blueprint (Neon is external).
- Produces: `docs/deploy.md`, a step-by-step runbook:
  1. Create a Neon project with Postgres 17 in a US East region, and copy the pooled connection string.
  2. Convert it to JDBC form: `jdbc:postgresql://<host>/<db>?sslmode=require`, with user and password as separate values.
  3. Create the Render Blueprint from the repo and enter the `sync: false` values.
  4. Generate the jobs token (`openssl rand -hex 32`), set it in Render and as GitHub secret `JOBS_TOKEN`; set GitHub variable `APP_URL`.
  5. Create Parker's account: temporarily set `APP_REGISTRATION_ENABLED=true`, register, set it back to `false`.
  6. Smoke-test checklist.
  7. Rotating secrets.
  8. "Why free tier sleeps" note.

- [ ] **Step 1: Build the image.** `docker build -t application-tracker:local .`. Expected: success.
- [ ] **Step 2: Run it under the free-tier memory limit** against the local compose Postgres:
  - Start the database with `docker compose up -d`.
  - Run the image with `--memory=512m`, `-p 8080:8080`, the datasource env pointing at the compose Postgres (`host.docker.internal` and its mapped port), `APP_JWT_SECRET=$(openssl rand -base64 48)` and `APP_JOBS_TOKEN=test`.
  - Expected: `curl localhost:8080/actuator/health/readiness` returns `{"status":"UP"}` within 90 s.
- [ ] **Step 3: Measure.**
  - `docker stats --no-stream` shows memory under 400 MiB after logging in as demo and opening `/applications`, `/dashboard` and a detail page.
  - Record the startup time from the log (`Started ApplicationTrackerApplication in X seconds`) in `docs/deploy.md`.
  - If memory ≥ 400 MiB, lower `MaxRAMPercentage` / metaspace and re-measure before continuing.
- [ ] **Step 4: Fail-fast check.** Run the image without `APP_JWT_SECRET`. Expected: the container exits with a clear startup error.
- [ ] **Step 5: Validate the Blueprint.** If the `render` CLI is available, run `render blueprints validate render.yaml`. Otherwise check the YAML parses and compare the keys against Render's Blueprint docs.
- [ ] **Step 6: Commit** with `chore: Dockerfile tuned for 512MB, Render blueprint, prod profile, deploy runbook`.

---

### Task 20: Design pass (orchestrator runs this, not a subagent)

- [ ] **Step 1: Seed and run.** Run the app locally with `APP_DEMO_ENABLED=true`.
- [ ] **Step 2: Critique.** Invoke the `impeccable` skill for a critique and polish of `/login`, `/applications`, the detail page, `/dashboard` and `/resumes`, in light and dark mode and at mobile width (375 px).
  - Constraints: keep Pico.css, no build step, no inline scripts or styles (CSP), keep every test green.
- [ ] **Step 3: Apply and verify.** Apply the fixes it recommends, then run `./gradlew test`. Expected: PASS.
- [ ] **Step 4: Commit** with `style: design polish pass`.

---

### Task 21: Milestone review, merge, deploy (orchestrator + Parker)

- [ ] **Step 1: Send Parker's to-do list early.** When Task 19 starts, send Parker **one** message listing what only they can do, so it's ready by now:
  - sign in to the Render plugin (`/mcp`);
  - create the Neon project (`docs/deploy.md` step 1);
  - be available to paste secrets into the Render and GitHub settings pages.
- [ ] **Step 2: Whole-branch code review** via `superpowers:requesting-code-review`, plus a security review of the branch (focus: isolation, auth chains, CSRF/CSP, the jobs token, secrets). Fix every important finding, with tests, before continuing.
- [ ] **Step 3: Open the PR.** `gh pr create --base main --head m1-usable-live` with a summary and test evidence. Wait for CI to go green.
- [ ] **Step 4: Merge** (squash is not required; keep the history).
- [ ] **Step 5: Deploy** following `docs/deploy.md` with Parker. Then check the GitHub Actions `jobs.yml` manual run of `demo-reset` returns 200.
- [ ] **Step 6: Smoke-test the live URL:**
  - the demo login works and the dashboard shows charts;
  - Parker's account is created and registration is turned back off;
  - `/swagger-ui.html` loads;
  - an API login and `GET /api/v1/applications` work with the token;
  - the cold start after 15+ idle minutes stays under 90 s.
- [ ] **Step 7: Update the README** with the live link, the demo login, the free-hosting wake-up note ("first load can take up to a minute") and a screenshot of the dashboard. Commit to `main`.
- [ ] **Step 8: Check-in #2.** Tell Parker the app is live and ask them to use it for a few days.
