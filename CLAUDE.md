# CLAUDE.md

Behavioral guidelines to reduce common LLM coding mistakes. Merge with project-specific instructions as needed.

**Tradeoff:** These guidelines bias toward caution over speed. For trivial tasks, use judgment.

## 1. Think Before Coding

**Don't assume. Don't hide confusion. Surface tradeoffs.**

Before implementing:

- State your assumptions explicitly. If uncertain, ask.
- If multiple interpretations exist, present them - don't pick silently.
- If a simpler approach exists, say so. Push back when warranted.
- If something is unclear, stop. Name what's confusing. Ask.

## 2. Simplicity First

**Minimum code that solves the problem. Nothing speculative.**

- No features beyond what was asked.
- No abstractions for single-use code.
- No "flexibility" or "configurability" that wasn't requested.
- No error handling for impossible scenarios.
- If you write 200 lines and it could be 50, rewrite it.

Ask yourself: "Would a senior engineer say this is overcomplicated?" If yes, simplify.

## 3. Surgical Changes

**Touch only what you must. Clean up only your own mess.**

When editing existing code:

- Don't "improve" adjacent code, comments, or formatting.
- Don't refactor things that aren't broken.
- Match existing style, even if you'd do it differently.
- If you notice unrelated dead code, mention it - don't delete it.

When your changes create orphans:

- Remove imports/variables/functions that YOUR changes made unused.
- Don't remove pre-existing dead code unless asked.

The test: Every changed line should trace directly to the user's request.

## 4. Goal-Driven Execution

**Define success criteria. Loop until verified.**

Transform tasks into verifiable goals:

- "Add validation" → "Write tests for invalid inputs, then make them pass"
- "Fix the bug" → "Write a test that reproduces it, then make it pass"
- "Refactor X" → "Ensure tests pass before and after"

For multi-step tasks, state a brief plan:

```
1. [Step] → verify: [check]
2. [Step] → verify: [check]
3. [Step] → verify: [check]
```

Strong success criteria let you loop independently. Weak criteria ("make it work") require constant clarification.

---

**These guidelines are working if:** fewer unnecessary changes in diffs, fewer rewrites due to overcomplication, and
clarifying questions come before implementation rather than after mistakes.

---

## Tech Stack

- **Language:** Kotlin 2.4 on Java 25 (Temurin)
- **Framework:** Spring Boot 4.0.5 with Spring MVC
- **Build:** Gradle 9.4.1 (Groovy DSL) — use `./gradlew`, not a global install
- **Database:** PostgreSQL 18.3 (via Docker Compose)
- **Testing:** JUnit 5, Testcontainers, Spring Boot Test
- **Native:** GraalVM native-image support via `org.graalvm.buildtools.native`

## Architecture Notes

- **Base package:** `com.example.donations`
- **App entry point:** `DonationsApplication.kt` — standard Spring Boot main class
- **Test entry point:** `TestDonationsApplication.kt` — boots the app with Testcontainers configuration for local dev
  (`./gradlew bootTestRun`, or run from IDE). Needs Docker, but *not* the Compose PostgreSQL below — Testcontainers
  starts its own. Startup logs `Started DonationsApplicationKt`, which is correct: the test entry point delegates via
  `fromApplication<DonationsApplication>()`.
- **Database config:** `application.yaml` defaults to `localhost:5432/donations` (requires the Docker Compose PostgreSQL
  container, bound to loopback); overridable via `SPRING_DATASOURCE_URL` / `_USERNAME` / `_PASSWORD` env vars
- **Server:** port 8081; session cookie is `HttpOnly` + `SameSite=Lax` (plus `Secure` in `prod`)
- **Flyway:** enabled (`spring.flyway.enabled: true`); migrations V1–V10 live in `src/main/resources/db/migration/` —
  applied migrations are immutable, schema changes go in new versions
- **Profiles:** `dev` enables CORS (`app.cors.enabled`, origins via `APP_CORS_ALLOWED_ORIGINS`, default
  `http://localhost:8080`); `prod` disables springdoc (Swagger UI + api-docs) and marks the session cookie `Secure`

## Where Documents Go

Save new documents in these folders, never in the repo root or `tasks/`. This overrides skill defaults (e.g. `SPEC.md`
in the root, `tasks/plan.md`, `tasks/todo.md`):

- **Ideas** (raw, not yet approved) → `docs/ideas/kebab-subject.md`
- **Specs** (what and why) → `docs/specs/kebab-subject.md`
- **Plans** (how, in order) → `docs/plans/kebab-subject.md`, task list in `docs/plans/kebab-subject-todo.md`
- **Decisions** → `docs/decisions/ADR-NNN-kebab-title.md` (see below)

Use the same subject name across idea, spec and plan, and link each to the next. See `AGENTS.md` for details.

## Decision Records

Significant or hard-to-reverse decisions (auth, data model, deploy/infra, framework/major dependency, breaking API
changes) get an ADR in `docs/decisions/`. Copy `docs/decisions/ADR-template.md` to `ADR-NNN-kebab-title.md`, fill all
six sections, and add a row to the index in `docs/decisions/README.md`. Link the ADR from the driving spec/plan. **Never
edit an Accepted ADR — supersede it with a new one.** See `docs/decisions/README.md` for the full process.

## Agents and Skills

- Process: use the agent-skills commands (`/spec`, `/plan`, `/build`, `/agent-skills:review`, `/ship`), saving documents
  where "Where Documents Go" says.
- Code standards: when writing, refactoring or reviewing Kotlin code, apply the `clean-code` and `spring-boot-standards`
  skills. Project rules in this file, AGENTS.md and the ADRs win over both.
- Reviews: code reviews use `clean-code` and `spring-boot-standards` as criteria, in addition to the reviewer's own
  checklist.
- Implementation: tasks already planned in `docs/plans/*-todo.md` can be delegated to the `spring-boot-standards`
  subagent, one task at a time, passing the task, its acceptance criteria and the files involved.