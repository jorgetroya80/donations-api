# JPA Endpoint Review

## Problem Statement

How might we confirm every endpoint's data access follows JPA/Hibernate best practice — and learn those standards — with evidence, not opinion?

## Recommended Direction

**Endpoint-by-endpoint audit (A), backed by measured SQL counts (B).** For each of the 22 endpoints (12 GET, 5 POST, 5 PUT), trace controller → service → repository → entity and check four areas: entity mapping, fetching/N+1, transactions, queries/repositories. Criteria: `kotlin-backend-jpa-entity-mapping` and `spring-boot-standards` skills, plus Hibernate docs where they disagree.

Measure each endpoint's statement count with Hibernate statistics (`hibernate.generate_statistics` in the test profile, `Statistics.prepareStatementCount` per request) inside the existing Testcontainers integration tests. Lists are seeded with ≥3 rows so N+1 shows up. A finding is "real" when the count or a log proves it; otherwise it's labeled style.

Prior art: `docs/plans/db-query-optimization.md` reviewed entities/repositories up to V7 and fixed donor search and `User.roles` N+1. This review covers everything since (audit log, V8–V9, `AuditableEntity`) and re-checks the rest per endpoint.

## Known Leads (from initial scan)

- `Donor`/`Expense`/`Donation` are final Kotlin classes; `build.gradle` has `kotlin-jpa` (no-arg) but no `allOpen` for `@Entity` → Hibernate may not proxy `Donor`, making `Donation.donor` LAZY ineffective.
- Transaction placement inconsistent: class-level `readOnly` (Donation/Expense/Report services) vs per-method (Donor/User).
- Report aggregates return `List<Array<Any>>` (`DonationRepository.kt:38`, `ExpenseRepository.kt:22`) instead of typed projections.
- Explicit `.save()` on already-managed entities in update methods.

## Key Assumptions to Validate

- [ ] **Final entity classes break lazy loading.** Test: load a `Donation` without the entity graph, check `Hibernate.isInitialized(donation.donor)` and the SQL count.
- [ ] **Hibernate statistics give accurate per-request counts in MockMvc tests.** Test: clear stats, call `GET /donors/{id}`, expect exactly 1 statement.
- [ ] **Existing integration tests cover all 22 endpoints.** Test: map endpoints to tests; note gaps.
- [ ] **The earlier review is still valid for V1–V7 code.** Test: the per-endpoint pass confirms or contradicts it.

## MVP Scope

**In:**

1. Endpoint inventory: method, path, service method, repository calls, transaction mode.
2. SQL count per endpoint (≥3 rows seeded for lists).
3. Findings report: severity (bug / perf / standard / style), `file:line`, evidence, fix.
4. Fix plan in `docs/plans/jpa-review.md` + `docs/plans/jpa-review-todo.md` for real findings.

**Out:** applying fixes (that's `/build`), CI guard tests, index tuning.

**Effort:** ~45 min statistics harness, ~3 h audit (≈8 min/endpoint), ~30 min report + plan. About half a day.

## Not Doing (and Why)

- **SQL-count guard tests in CI** — useful later; first learn what the right counts are. Revisit after fixes land.
- **Index / query-plan tuning** — done in `db-query-optimization`; small dataset; react to `pg_stat_statements` instead.
- **Schema changes** — review is read-only; any Flyway change becomes its own planned task.
- **API design / security review** — separate concerns, already covered by remediation and hardening work.
- **ADR** — a review isn't a decision; a fix that changes conventions (e.g. `allOpen`) may get one.

## Open Questions

- Keep the statistics harness as a permanent test helper, or throw it away after the report?
- Style-only findings (transaction placement, explicit `.save()`): fix for consistency, or document the convention and leave as is?
