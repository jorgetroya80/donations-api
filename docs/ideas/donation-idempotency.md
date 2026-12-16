# Donation Idempotency

## Problem Statement

How might we make sure one donation form submission is saved once, even when the request reaches the API twice
(double-click, client retry, flaky network), without blocking donations the user really means to record twice?

## Context

Found during the JPA review (`docs/plans/jpa-review.md`, finding F12).

`DonationService.createDonation` checks for a duplicate before inserting: same donor, amount, date and type
(`existsByDonorAndAmountAndDonationDateAndDonationType`). A match returns a warning (`saved = false`) unless the
request sets `confirmDuplicate`. The type is part of the rule on purpose: a tithe and an offering of the same amount on
the same day are two donations (Jorge, 2026-12-16).

The check runs before the insert, so it does not protect against the same submission arriving twice:

| Same donor, amount, date | Today |
|---|---|
| Tithe, then offering | 2 donations, no warning (different type) |
| Tithe, then tithe again | Warning; saved only with `confirmDuplicate` |
| Same tithe submission sent twice at almost the same time | **Both saved**, no warning |
| Anonymous donation sent twice | **Both saved** (anonymous donations are never checked) |

A unique constraint on donor + amount + date + type cannot fix this: real duplicates are allowed after confirmation.
The money is then counted twice in reports, the balance and the donor's statement.

## Recommended Direction

**One key per form submission, stored on the donation, unique in the database.**

- HTTP: the standard `Idempotency-Key` request header (IETF draft "The Idempotency-Key HTTP Header Field"; same name as
  Stripe, PayPal, Adyen). The client generates it once per submission (`crypto.randomUUID()`) and reuses it on retries.
- Internal name: `submission_id` (column on `donations`, `submissionId` in Kotlin) — Jorge, 2026-12-16. Chosen over
  `transaction_id`, which treasurers could read as a bank transfer reference.
- Flow on `POST /api/v1/donations` with the header:
  1. Same duplicate check as today (warning and `confirmDuplicate` unchanged).
  2. Insert the donation with `submission_id` = header value.
  3. If the insert hits the unique constraint, another request with the same key won: load the donation by
     `submission_id` and return it as the response (201, same body). No second donation, no second audit row.
- Without the header the endpoint behaves exactly as today, so existing clients keep working.
- A new submission (new key) is a new donation: a deliberate second tithe still gets the warning and can be confirmed.

Example:

| Request | `Idempotency-Key` | Result |
|---|---|---|
| Click 1 | `3f2b…` | Donation 612 created |
| Click 2, 50 ms later | `3f2b…` | Key already used → returns donation 612 |
| Next day, new tithe | `9a71…` | Donation 613 created (warning if same donor, amount, date, type) |

## Alternative Considered

**Generic `idempotency_keys` table** (key, user, request hash, stored response, expiry). Works for every endpoint and can
reject a reused key with a different body (422). Not chosen: more code, needs cleanup of old keys, and only donations
have the double-save risk today. Revisit if expenses or other writes need the same protection.

## Key Assumptions to Validate

- [ ] The frontend (`donations-frontend`) can generate one key per submission and resend it on retry — check the
      donation form's submit and retry code.
- [ ] Double submissions happen or are likely (double-click, mobile network retries) — check prod for donations with
      the same donor, amount, date, type and close `created_at`.
- [ ] A nullable unique column is enough: Postgres allows many NULLs in a unique column, so old rows and requests
      without the header are unaffected — confirm in a migration test.

## MVP Scope

In:
- Flyway migration: `ALTER TABLE donations ADD COLUMN submission_id VARCHAR(255)` + unique constraint
- `Donation.submissionId`; controller reads `Idempotency-Key`; service handles the unique clash and returns the
  existing donation
- Tests: same key twice (sequential and concurrent) → one donation, same response; no header → today's behavior;
  tithe + offering → two donations
- Frontend: send the header from the donation form

Out:
- Other endpoints (expenses, donors, users)
- Rejecting a reused key with a different body (422)
- Key expiry or cleanup

## Not Doing (and Why)

- **Unique constraint on donor + amount + date + type** — blocks legitimate confirmed duplicates.
- **Server-side time window ("same donation within 10 s")** — guesses intent, still racy without a lock.
- **Making the header required** — breaks existing clients; optional first, required later if wanted.

## Open Questions

- Does this need an ADR? It changes the data model and the API contract (new optional header).
- Same key with a different body: return the stored donation (MVP) or 422?
