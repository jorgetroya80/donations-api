# Plan: JPA Endpoint Review

## Context

Idea: `docs/ideas/jpa-review.md`. Gut check + learning: confirm all 22 endpoints follow JPA/Hibernate best practice (entity mapping, fetching/N+1, transactions, queries), with SQL counts as evidence. Output = findings report + fix plan. Fixes are NOT applied here (later `/build`). Prior review `docs/plans/db-query-optimization.md` covered up to V7.

Decisions:
- Statement-count harness is **throwaway**: used during audit, never committed. Numbers live in the report.
  **Changed (Jorge, 2026-12-15):** after the fixes it becomes a committed guard test with 4 assertions (FX8). This
  reverses "CI guard tests: not doing" in the idea doc, scoped to the N+1-prone endpoints only.
- Style findings (transaction placement, redundant `.save()`) get **fix tasks for consistency**.

Deliverables (per CLAUDE.md "Where Documents Go", not `tasks/`):
- `docs/plans/jpa-review.md` — this plan, its task checklist, and Endpoint Inventory + Findings sections (filled during audit); Phase 3 fix tasks added here too
- Link idea → plan (`docs/ideas/jpa-review.md` gets a "Plan:" link)

Criteria: `kotlin-backend-jpa-entity-mapping` + `spring-boot-standards` skills; project rules/ADRs win.

## Endpoints (22)

| Module | Endpoints | Service / repo |
|---|---|---|
| Donors | GET list(search), GET /{id}, POST, PUT /{id} | `DonorService`, `DonorRepository` |
| Donations | GET list(date range), GET /{id}, POST, PUT /{id} | `DonationService`, `DonationRepository` (entity graphs on donor) |
| Expenses | GET list, GET /{id}, POST, PUT /{id} | `ExpenseService`, `ExpenseRepository` |
| Reports | GET donations, expenses, balance, donors/{id}/statement | `ReportService` (aggregates, `List<Array<Any>>`) |
| Users/Auth | GET list, GET /{id}, POST, PUT /{id}, PUT /me/password, POST /login | `UserService`, `AuthService`, `AppUserDetailsService`, `UserRepository` (EAGER `roles`, `@BatchSize`) |

Cross-cutting on every write: `AuditService` (`Propagation.MANDATORY`), `AuditableEntity` + `AuditorAwareConfig`.

## Approach

Harness (throwaway, local only): one `@SpringBootTest @AutoConfigureMockMvc @Import(TestcontainersConfiguration::class)` class in `src/test/kotlin/com/example/donations/`, reusing `TestAuth.loginAsAdmin` / `loginActivated` (`src/test/kotlin/.../TestAuth.kt`) and the setup pattern in `DonationRecordingTest.kt`. Enable `spring.jpa.properties.hibernate.generate_statistics=true` via `@SpringBootTest(properties=…)`. Per call: `statistics.clear()` → `mockMvc.perform(...)` → log `prepareStatementCount` + `entityLoadCount` + `collectionFetchCount`. Seed ≥3 rows (donors with donations, expenses, users) so N+1 shows. Delete file before finishing.

Per endpoint, record in Inventory: method+path → service method → repository calls → tx mode → statement count → expected count.

Finding format: severity (bug / perf / standard / style) · area · `file:line` · evidence (count/log) · fix.

## Tasks

Decisions (Jorge, 2026-12-15): harness is throwaway; style findings get consistency fix tasks.

Per module audit (T3–T7), the steps are the same:
1. Read controller → service → repository → entity for each endpoint.
2. Add a row to **Endpoint Inventory**: method+path, service method, repository calls, tx mode, expected count, measured count.
3. Call each endpoint in the harness; record the measured count.
4. Check the 4 areas: entity mapping, fetching/N+1, transactions, queries/repositories.
5. Add each issue to **Findings**: severity · area · `file:line` · evidence · fix.

### Phase 1 — Harness + leads (dependency for all)

- [x] **T1 — Statement-count harness + baseline** (S · ~45 min · deps: none)
  - [x] Create throwaway `src/test/kotlin/com/example/donations/JpaStatementCountTest.kt` (`@SpringBootTest(properties = ["spring.jpa.properties.hibernate.generate_statistics=true"])`, `@AutoConfigureMockMvc`, `@Import(TestcontainersConfiguration::class)`)
  - [x] Reuse `TestAuth.loginAsAdmin` / `loginActivated` and setup from `DonationRecordingTest.kt`
  - [x] Helper: `statistics.clear()` → `mockMvc.perform(...)` → log `prepareStatementCount`, `entityLoadCount`, `collectionFetchCount`
  - [x] Seed ≥3 donors (each with donations), ≥3 expenses, ≥3 users
  - [x] Measure per-request overhead (session/security) with a no-DB call
  - [x] AC: `GET /api/v1/donors/{id}` = expected count after overhead; same counts on 2 runs
  - [x] Verify: `./gradlew test --tests '*JpaStatementCount*'`, read log
  - Result (2026-12-15): overhead 0 statements; `GET /donors/{id}` 1 statement, 1 entity load, both runs. Overhead probe used an unmapped path (returned 500: non-JPA side issue, raised separately).

- [x] **T2 — Validate final-entity proxy lead** (XS · ~20 min · deps: T1)
  - [x] Load `Donation` via non-graph path (`findByDonorIdAndDonationDateBetween` / donor statement)
  - [x] Log `Hibernate.isInitialized(donation.donor)` + statement count
  - [x] Check startup log for Hibernate proxy warnings on `Donor`
  - [x] AC: lead confirmed or refuted, evidence in Findings
  - Result (2026-12-15): **refuted.** Compiled `Donor` is not final (`javap`: `public class … Donor`, getters non-final) although `build.gradle` has no `allOpen` block — most likely `kotlin.plugin.jpa` 2.4.20 now opens `@Entity` classes (inferred, not checked in Kotlin docs). `em.find(Donation)`: 1 statement, donor is `Donor$HibernateProxy`, not initialized. `findByDonorIdAndDonationDateBetween` (3 rows): 1 statement, donors not initialized. No proxy warnings at startup.

- [ ] **Checkpoint 1:** counts trustworthy, T2 outcome known — report to Jorge before audit

### Phase 2 — Audit, one vertical slice per module

- [x] **T3 — Donors** (4 endpoints · ~30 min · deps: T1): search query, unique `national_id` handling, update path
- [x] **T4 — Donations** (4 endpoints · ~40 min · deps: T1, T2): entity graphs, `existsBy…` duplicate check, donor association on create/update
- [x] **T5 — Expenses** (4 endpoints · ~25 min · deps: T1)
- [x] **T6 — Reports** (4 endpoints · ~35 min · deps: T1): aggregates, `Array<Any>` vs typed projection, donor statement fetches
- [x] **T7 — Users/Auth + audit log** (6 endpoints · ~50 min · deps: T1): EAGER `roles` + `@BatchSize`, login path, `AuditService` `MANDATORY`, `AuditableEntity` mapping vs V8–V9
  - AC per task: every endpoint in the module has an inventory row with measured count; every finding has evidence + `file:line`

- [x] **Checkpoint 2:** 22 inventory rows filled; findings reviewed with Jorge (proceeded to T8, 2026-12-15)

### Phase 3 — Fix plan

- [x] **T8 — Write fix tasks** (S · ~20 min · deps: Checkpoint 2)
  - [x] Add a "Fix Tasks" section to this doc: one task per real finding (AC, verification, files)
  - [x] Add style consistency tasks: one `@Transactional` convention across all services; redundant `.save()` per chosen convention
  - [x] Flag tasks needing an ADR — none: `allOpen` is moot (F1), and the conventions are reversible code style
- [ ] **T9 — Cleanup** (XS · ~10 min · deps: T8)
  - [x] Keep `JpaStatementCountTest.kt` untracked until the perf fixes (FX3–FX5) are measured; FX8 turns it into the guard test
  - [ ] `./gradlew check` green
  - [ ] `git status` shows docs (+ untracked harness) only

- [ ] **Checkpoint 3:** Jorge approves fix list → `/build`

## Endpoint Inventory

_Filled during T3–T7._

| Method | Path | Service method | Repository calls | Tx mode | Expected | Measured |
|---|---|---|---|---|---|---|
| GET | `/api/v1/donors` | `DonorService.listDonors` | `findAll(pageable)`; `+ count` when page is full | method `readOnly` | 1 (2 if page full) | 1; `size=2`: 2 |
| GET | `/api/v1/donors?search=` | `DonorService.listDonors` | `search` (JPQL, LIKE + ESCAPE, V8 trigram index) | method `readOnly` | 1 | 1 |
| GET | `/api/v1/donors/{id}` | `DonorService.getDonor` | `findById` (`getOrThrow`) | method `readOnly` | 1 | 1 |
| POST | `/api/v1/donors` | `DonorService.createDonor` | `existsByNationalId`, `save` (insert), audit: `findIdByUsername` + insert | method RW | 4 | 4 (duplicate → 409 after 1) |
| PUT | `/api/v1/donors/{id}` | `DonorService.updateDonor` | `findById`, [`existsByNationalId` if changed], dirty-check update, audit: `findIdByUsername` + insert | method RW | 4 (5 with new nationalId) | 4 / 5; no-change: 3 (no UPDATE) |
| GET | `/api/v1/donations` | `DonationService.listDonations` | `findByDonationDateBetween` (`@EntityGraph` donor, LEFT JOIN); `+ count` when page full | class `readOnly` | 1 (2 if page full) | 1 (12 entities: 9 donations + 3 donors); `size=2`: 2 |
| GET | `/api/v1/donations/{id}` | `DonationService.getDonation` | `findById` (`@EntityGraph` donor) | class `readOnly` | 1 | 1 (with or without donor) |
| POST | `/api/v1/donations` | `DonationService.createDonation` | [`findById` donor], [`existsByDonorAndAmount…`], insert, audit ×2 | method RW | 5 with donor, 3 anonymous | 5 / 3; duplicate unconfirmed: 2 (no write) |
| PUT | `/api/v1/donations/{id}` | `DonationService.updateDonation` | `findById` (graph), [`findById` donor], dirty-check update, audit ×2 | method RW | 4 (5 with new donor) | 4 / 5; same donor: 3 (no UPDATE) |
| GET | `/api/v1/expenses` | `ExpenseService.listExpenses` | `findByExpenseDateBetween`; `+ count` when page full | class `readOnly` | 1 (2 if page full) | 1; `size=2`: 2 |
| GET | `/api/v1/expenses/{id}` | `ExpenseService.getExpense` | `findById` (`getOrThrow`) | class `readOnly` | 1 | 1 |
| POST | `/api/v1/expenses` | `ExpenseService.createExpense` | insert, audit ×2 | method RW | 3 | 3 |
| PUT | `/api/v1/expenses/{id}` | `ExpenseService.updateExpense` | `findById`, dirty-check update, audit ×2 | method RW | 4 | 4; no-change: 3 (no UPDATE) |
| GET | `/api/v1/reports/donations` | `ReportService.donationSummary` | `sumByTypeAndDateBetween` (GROUP BY), `sumAmountByDateBetween` | class `readOnly` | 2 | 2 (0 entities) |
| GET | `/api/v1/reports/expenses` | `ReportService.expenseSummary` | `sumByCategoryAndDateBetween` (GROUP BY), `sumAmountByDateBetween` | class `readOnly` | 2 | 2 (0 entities) |
| GET | `/api/v1/reports/balance` | `ReportService.balance` | 2× `sumAmountByDateBetween` (donations, expenses) | class `readOnly` | 2 | 2 (0 entities) |
| GET | `/api/v1/reports/donors/{id}/statement` | `ReportService.donorStatement` | `findById` donor, `findByDonorIdAndDonationDateBetween` | class `readOnly` | 2 | 2 (4 entities: donor + 3 donations; donor proxies not touched) |
| GET | `/api/v1/users` | `UserService.listUsers` | `findAll(pageable)` + 1 batched `user_roles` SELECT (`@BatchSize`); `+ count` when page full | method `readOnly` | 2 (3 if page full) | 2 (4 users, 1 collection fetch); `size=2`: 3 |
| GET | `/api/v1/users/{id}` | `UserService.getUser` | `findById` (EAGER roles joined) | method `readOnly` | 1 | 1 |
| POST | `/api/v1/users` | `UserService.createUser` | `existsByUsername`, insert user, 1 insert per role, audit ×2 | method RW | 4 + roles | 5 (1 role) / 6 (2 roles) |
| PUT | `/api/v1/users/{id}` | `UserService.updateUser` | `findById`, [`existsByUsername`], dirty-check update, roles collection, audit ×2 | method RW | 3 no change, 4 password, roles: +diff | active only: 3; password: 4; roles change: 7; **same roles: 7** |
| PUT | `/api/v1/users/me/password` | `UserService.changeOwnPassword` | `findByUsername` (+ roles SELECT), update, audit ×2 | method RW | 4 | 5 |
| POST | `/api/v1/login` | `AuthService.login` | `AppUserDetailsService.findByUsername` (+ roles), `AuthService` `findByUsername` again (+ roles) | none (auto-commit per call) | 2 | 4 (user + roles loaded twice); bad password: 2 |

## Findings

_Filled during T2–T7._

| # | Severity | Area | Location | Evidence | Fix |
|---|---|---|---|---|---|
| F1 | none (refuted lead) | Entity mapping / fetching | `donation/Donation.kt` (`donor` LAZY), `donor/Donor.kt` | T2: `Donor` compiled non-final; donor loaded as uninitialized `HibernateProxy`; 1 statement per load | None. Lazy loading works. |
| F2 | bug (low likelihood) | Transactions / constraints | `donor/DonorService.kt:38`, `:62`; `infrastructure/error/GlobalExceptionHandler.kt` | Check-then-act: `existsByNationalId` then insert/update. Two concurrent requests both pass the check; the `UNIQUE` on `national_id` (V4) rejects the second with `DataIntegrityViolationException`, which has no handler → 500 instead of 409 (code reading; race not reproduced) | Keep the pre-check for the friendly message; add a `DataIntegrityViolationException` handler mapping unique violations to 409 |
| F3 | style | Transactions | `donor/DonorService.kt:74`, `donation/DonationService.kt:74`, `expense/ExpenseService.kt:60`, `user/UserService.kt:82`, `:109` | `save()` on a managed entity in update methods adds nothing: no-change PUT shows 0 updates, changed PUT 1 update with or without it (dirty checking) | Per chosen convention: drop `save()` on managed entities (keep it for new ones) |
| F4 | style | Transactions | `donor/DonorService.kt:22`, `:33`, `:36`, `:57`; `user/UserService.kt:29-97`; `user/AuthService.kt:29` (none) | Per-method `@Transactional` (Donor, User); Donation/Expense/Report services use class-level `readOnly` + method override | One convention for all services (fix task in T8) |
| O1 | observation (not JPA) | Audit | `donor/DonorService.kt:75`, `donation/DonationService.kt:75`, `expense/ExpenseService.kt:61` | No-change PUT still writes an `UPDATE` audit row (inserts=1, updates=0), donors, donations and expenses | Confirm intent against ADR-006; no JPA change |
| O2 | observation | Queries | `infrastructure/audit/AuditService.kt:33` | Every write runs `findIdByUsername` (1 extra SELECT per write), even in `changeOwnPassword` where the user is already loaded | Leave: 1 indexed SELECT per write at this scale; revisit only if writes get hot |
| P1 | good practice (keep) | Fetching | `donation/DonationRepository.kt:22-32` | `@EntityGraph(donor)` on `findById` and the paged list: 1 statement for 9 donations + 3 donors; no N+1, no `LazyInitializationException` with `open-in-view: false`; paging stays in SQL (ManyToOne join, no collection) | None |
| P2 | good practice (keep) | Queries | `report/ReportService.kt` | Reports aggregate in SQL (`SUM`/`GROUP BY`, 0 entity loads); `readOnly` class-level tx; statement loads only the donor's rows, lazy donor never initialized | None |
| P3 | good practice (keep) | Fetching | `user/User.kt` (`@BatchSize(100)`) | `GET /users`: 4 users + roles in 2 statements, not 1+N (fix from `db-query-optimization` holds) | None |
| P4 | good practice (keep) | Entity mapping / transactions | `infrastructure/audit/AuditLogEntry.kt`, `AuditService.kt` | Append-only columns all `updatable = false`; `Propagation.MANDATORY` ties the audit row to the write's transaction; `ddl-auto: validate` passes against V9 | None |
| F5 | standard | Queries | `donation/DonationRepository.kt:34-38`, `expense/ExpenseRepository.kt:18-22`; casts at `report/ReportService.kt:29`, `:49` | Aggregates return `List<Array<Any>>`; service casts `row[0] as DonationType` / `row[1] as BigDecimal`. A query change breaks at runtime, not compile time | Typed projection: JPQL constructor expression (`SELECT new …TypeTotal(d.donationType, SUM(d.amount))`) or a Kotlin interface/record projection |
| F6 | perf (minor) | Queries | `report/ReportService.kt:33`, `:53` | Donation and expense summaries run 2 statements each; the grand total is the sum of the GROUP BY rows already fetched | Sum the rows in memory → 1 statement; `sumAmountByDateBetween` stays for `balance` |
| F7 | bug (minor) | Queries | `donation/DonationRepository.kt:46` | `findByDonorIdAndDonationDateBetween` has no ORDER BY, so statement line order depends on the Postgres plan (code reading; `FinancialReportsTest` does not assert order) | `…OrderByDonationDateAscIdAsc` |
| F8 | perf / correctness (minor) | Entity mapping | `user/UserService.kt:75`; `user/User.kt:36` | `user.roles = newRoles` swaps the collection instance, so Hibernate deletes every `user_roles` row and re-inserts them, even when the roles are identical: same-roles PUT = 7 statements vs 3 for a no-op. The owner is then dirty, so `updated_at`/`updated_by` change on a no-op | Assign only when the set differs (`if (newRoles != user.roles)`), or make `roles` a `MutableSet` and update it in place |
| F9 | perf (minor) | Fetching | `user/AuthService.kt:52`; `user/AppUserDetailsService.kt`; `user/UserRepository.kt:8` | Login loads the same user twice (UserDetailsService, then `AuthService` for `mustChangePassword`), each as user + separate EAGER roles SELECT: 4 statements, 2 collection fetches | `@EntityGraph(attributePaths = ["roles"])` on `findByUsername` (4 → 2); optionally read `mustChangePassword` once (custom `UserDetails`) (→ 1) |
| F10 | style | Entity mapping | `user/User.kt:17-36` | `User` is hand-written `open class` / `open var` with placeholder defaults (`""`, `emptySet()`); other entities are plain classes. `kotlin.plugin.jpa` already opens and no-args entities (T2) | Match the other entities: plain `class`, no `open`, no placeholder defaults |
| F11 | bug (validation, not JPA) | Validation / constraints | `donation/DonationDtos.kt:12-14`, `:34`; `expense/ExpenseDtos.kt:14-16`, `:35`; `db/migration/V5__create_donations.sql:3`, `V6__create_expenses.sql:3` | Found in FX1: `PUT /donations/{id}` with `amount` 123456789012 → 500 (`DECIMAL(10,2)` overflow at commit; `AuditLogTest` relies on it). Code reading: create requests check only `DecimalMin(0.01)`, no upper bound or scale; update requests check nothing, so 0 or negative amounts pass and no DB `CHECK` stops them; more than 2 decimals is rounded silently by Postgres | Bean Validation on all 4 requests: `@DecimalMin("0.01")` + `@Digits(integer = 8, fraction = 2)` → 400 with field error |
| F12 | bug (concurrency, not JPA) | Transactions / constraints | `donation/DonationService.kt:41-52` | Code reading: duplicate check (donor + amount + date + type) runs before the insert, so the same submission sent twice at once saves 2 donations; anonymous donations are never checked. A unique constraint on those columns is not possible (confirmed duplicates are allowed; tithe + offering are 2 donations) | Not fixed here: `Idempotency-Key` header stored as unique `submission_id` on `donations` — see `docs/ideas/donation-idempotency.md` |

## Fix Tasks

Branch: `fix/jpa-review` (created before FX1). One task per `/build`, one commit each (Jorge commits). Not fixed here: O1
(audit row on no-op update — product question for ADR-006, not JPA) and O2 (leave).

Conventions chosen for the style findings (Jorge chose "fix for consistency"; no ADR — reversible code style):
- **Transactions:** class-level `@Transactional(readOnly = true)` on every service; write methods override with
  `@Transactional`. Already used by Donation, Expense and Report services (3 of 5).
- **`save()`:** only for new entities. Update methods rely on dirty checking and return the managed entity.
- **Entities:** plain `class`, no hand-written `open`, no placeholder defaults; `kotlin.plugin.jpa` handles both.

Measured counts below come from the throwaway harness (still untracked) run before and after each perf fix.

- [x] **FX1 — Map unique-constraint violations to 409** (S · ~30 min · F2 · deps: none)
  - Files: `infrastructure/error/GlobalExceptionHandler.kt`; test in `DonorManagementTest.kt`
  - RED: with `@MockitoSpyBean DonorRepository` returning `false` from `existsByNationalId`, `POST /donors` with an
    existing national ID → today 500
  - GREEN: `@ExceptionHandler(DataIntegrityViolationException::class)` → 409 ProblemDetail with a generic message (no
    constraint or SQL detail in the body)
  - AC: test passes; normal duplicate path still 409 with the existing message; `./gradlew check` green
  - Done: 409 only when Hibernate's `ConstraintKind` is `UNIQUE`; other `DataIntegrityViolationException`s still
    go to the 500 path (`AuditLogTest` numeric-overflow test expects 500). `DuplicateKeyException` was not usable:
    Spring 7 throws the plain `DataIntegrityViolationException` here. `./gradlew check`: 240 tests, 0 failures.
- [x] **FX2 — Order donor statement lines** (XS · ~15 min · F7 · deps: none)
  - Files: `donation/DonationRepository.kt`, `report/ReportService.kt`; test in `FinancialReportsTest.kt`
  - RED: create donations out of date order; statement must list them by date, then id
  - GREEN: rename to `findByDonorIdAndDonationDateBetweenOrderByDonationDateAscIdAsc`
  - AC: order test passes; `./gradlew check` green
  - Done: RED returned insertion order (2026-01-15 first); GREEN after rename. `./gradlew check`: 241 tests, 0
    failures. Harness call sites renamed too (untracked)
- [x] **FX3 — Typed report projections, one query per summary** (S · ~40 min · F5, F6 · deps: none)
  - Files: `donation/DonationRepository.kt`, `expense/ExpenseRepository.kt`, `report/ReportService.kt`, `report/ReportDtos.kt`
  - Change: JPQL constructor expressions (`SELECT new …(d.donationType, SUM(d.amount))`) returning typed rows; grand
    total = sum of rows in memory; `sumAmountByDateBetween` stays for `balance`
  - AC: no `Array<Any>` / `as DonationType` / `as ExpenseCategory` left (`grep`); `FinancialReportsTest` green unchanged;
    harness: `/reports/donations` and `/reports/expenses` 2 → 1 statement
  - Done: `DonationTypeTotal` / `ExpenseCategoryTotal` data classes next to their repositories (kept out of
    `report/` so the repositories don't depend on response DTOs; `ReportDtos.kt` unchanged). Harness: donations 2 → 1,
    expenses 2 → 1, balance 2, statement 2. AC grep empty. `./gradlew check`: 241 tests, 0 failures
- [x] **FX4 — Don't recreate `user_roles` on unchanged roles** (S · ~30 min · F8 · deps: none)
  - Files: `user/UserService.kt` (`updateUser`); test in `UserManagementTest.kt`
  - RED: PUT the same roles → `updated_at` (read via `UserRepository`) must not change; today it does
  - GREEN: assign `roles` only when the new set differs
  - AC: test passes; role change still emits `AuthorizationChanged`; harness: same-roles PUT 7 → 3 statements
  - Done: RED `updated_at` changed on same-roles PUT; GREEN with `takeIf { it != user.roles }`. Harness: same roles
    7 → 3; real role change still 7 (collection rewrite, expected). `roleChangeEmitsAuthorizationChange` green.
    `./gradlew check`: 242 tests, 0 failures
- [x] **FX5 — Fetch roles with the user on login** (XS · ~20 min · F9 · deps: none)
  - Files: `user/UserRepository.kt`
  - Change: `@EntityGraph(attributePaths = ["roles"])` on `findByUsername`
  - AC: `AuthEventTest`, `SecurityIntegrationTest`, `SessionSecurityTest` green; harness: `POST /login` 4 → 2,
    `PUT /me/password` 5 → 4. Loading the user once per login (custom `UserDetails`) is out of scope: it touches auth.
  - Done: harness login 4 → 2, bad password 2 → 1, `PUT /me/password` 5 → 4; 0 collection fetches. Auth test
    classes green (4 + 24 + 2). `./gradlew check`: 242 tests, 0 failures
- [x] **FX6 — One transaction and `save()` convention in all services** (S · ~30 min · F3, F4 · deps: FX4)
  - Files: `donor/DonorService.kt`, `user/UserService.kt` (class-level `readOnly` + write overrides);
    `donor/DonorService.kt:74`, `donation/DonationService.kt:74`, `expense/ExpenseService.kt:60`,
    `user/UserService.kt:82`, `:109` (drop `save()` on managed entities)
  - AC: refactor only, no new test; `./gradlew check` green before and after; harness counts unchanged for all write
    endpoints (dirty checking still flushes)
  - Done: `DonorService`, `UserService` class-level `readOnly`; 5 `save()` calls on managed entities removed (only
    create paths keep `save()`). Harness: all 24 write rows equal the inventory. `AuthService.login` left without
    `@Transactional` (not in this task's files; auth path). `./gradlew check`: 242 tests, 0 failures
- [x] **FX7 — `User` entity matches the others** (XS · ~15 min · F10 · deps: FX4, FX6)
  - Files: `user/User.kt` (plain `class`, no `open`, no placeholder defaults); call sites that relied on defaults
  - AC: `./gradlew check` green (`ddl-auto: validate` passes); `javap` shows `User` still non-final
  - Done: dropped `open` and the `""` / `emptySet()` placeholders; kept the real defaults `active = true`,
    `mustChangePassword = false` (as `Donor` keeps `active = true`). Only call site (`UserService.createUser`) passes
    every argument. `javap`: `public class`, no `final` members, synthetic no-arg constructor present.
    `./gradlew check`: 242 tests, 0 failures
- [x] **FX8 — Turn the harness into a query-count guard** (S · ~30 min · deps: FX1–FX7)
  - Files: new `src/test/kotlin/com/example/donations/QueryCountRegressionTest.kt`; delete `JpaStatementCountTest.kt`
    (never committed)
  - Keep the seed (≥3 rows per list) and the `statistics.clear()` → perform → `prepareStatementCount` helper; drop
    the T1–T7 print-only tests and the `println` logging
  - Assert exactly, one test per endpoint, named after the behavior it guards:
    - `GET /api/v1/donations` = 1 (donor fetched with `@EntityGraph`, no N+1)
    - `GET /api/v1/users` = 2 (roles batched by `@BatchSize`, no N+1)
    - `GET /api/v1/reports/donors/{id}/statement` = 2 (donor proxies not initialized)
    - `POST /api/v1/login` = 2 (roles fetched with the user, FX5)
  - Failure message names the likely cause (e.g. "N+1 on donation.donor — was @EntityGraph removed?")
  - AC: 4 tests green; removing `@EntityGraph` from `DonationRepository.findByDonationDateBetween` makes the
    donations guard fail (check once locally, then revert); `./gradlew check` green
  - Done: 4 tests green. Mutation check: without `@EntityGraph` the list returns 500 (`LazyInitializationException`,
    open-in-view off), not extra statements, so the guard asserts status 200 and the count, both with the likely
    cause in the message; source reverted. `JpaStatementCountTest.kt` deleted, never committed.
    `./gradlew check`: 239 tests (242 − 7 harness + 4 guard), 0 failures

- [x] **FX9 — Validate amounts on create and update** (M · ~55 min · F11 · deps: none)
  - Files: `donation/DonationDtos.kt`, `expense/ExpenseDtos.kt`; new
    `db/migration/V10__check_positive_amounts.sql`; `CLAUDE.md` (Flyway line says V1–V9); tests in `DonationRecordingTest.kt`,
    `ExpenseRecordingTest.kt`; `AuditLogTest.kt`
  - RED: `PUT` with `amount` 0, -5 and 123456789012, and `POST`/`PUT` with 3 decimals (1.234) → today 200/201 or 500
  - GREEN: `@field:DecimalMin(value = "0.01")` + `@field:Digits(integer = 8, fraction = 2)` on `amount` in
    `CreateDonationRequest`, `UpdateDonationRequest`, `CreateExpenseRequest`, `UpdateExpenseRequest` (`8 + 2` matches
    `DECIMAL(10,2)`)
  - `AuditLogTest` "Donation update failing at commit rolls back its audit entry" uses the overflow to fail at commit;
    after this it gets a 400 before the DB. Rework it to fail at commit another way (e.g. a `donor_id` that does not
    exist via a spied repository), keeping its intent
  - API change: 3-decimal amounts were rounded, now rejected with 400. Note it in the PR
  - Decided (Jorge, 2026-12-15): amounts must stay within what `DECIMAL(10,2)` allows (max 99999999.99, 2 decimals)
    and must be > 0, on create and update
  - V10 (Jorge, 2026-12-15): `ALTER TABLE donations ADD CONSTRAINT donations_amount_positive CHECK (amount > 0);`
    same for `expenses` (`expenses_amount_positive`). Blocks bad amounts written outside the API (manual SQL)
  - Before merge: run `SELECT count(*) FROM donations WHERE amount <= 0` (and `expenses`) in prod. If any row
    matches, V10 fails on deploy and the app does not start: fix those rows first
  - No ADR proposed: additive constraint, reversible by a later migration. Jorge's call
  - AC: all RED cases → 400 with `fields.amount`; valid 2-decimal amounts still accepted; a direct JDBC insert with
    `amount = 0` fails with a check violation; `./gradlew check` green (runs V10 on Testcontainers)
  - Done: RED 14 failures (6 API cases + 1 JDBC per entity); 99999999.99 boundary accepted before and after.
    `AuditLogTest` commit-failure test now adds a test-only `CHECK (amount <> 250.00)`, PUTs 250.00, drops the
    constraint in `finally`; same assertions (500, only CREATE audited, amount unchanged). `CLAUDE.md` line 95 → V1–V10.
    `./gradlew check`: 255 tests, 0 failures
  - Prod check (2026-12-16): 0 of 611 donations and 0 of 43 expenses with `amount <= 0` (SQL and API). V10 was then
    applied to prod early, by a local run of this branch with `.env` pointing at prod (installed 2026-12-16 11:51 UTC);
    `main` keeps working (Flyway ignores future migrations)

**Fix effort:** ~4 h total. FX1–FX5 are independent; FX6 waits for FX4 (both edit `UserService.updateUser`).

## Verification

- Review phase: inventory has a measured count for all 22 endpoints; every finding has evidence + `file:line`.
- Fix phase: each FX task's AC met; `./gradlew check` green after each; FX8 leaves `QueryCountRegressionTest` with 4
  assertions; `JpaStatementCountTest` never committed.
- `git status` on `docs/jpa-review`: only `docs/plans/jpa-review.md`, `docs/ideas/jpa-review.md` (+ untracked harness).

## Effort

Review: T1 ~45 min · T2 ~20 min · T3–T7 ~3 h · T8–T9 ~30 min. Fixes: ~3 h (see Fix Tasks).
