# PolicyPulse

A supplemental insurance policy billing and lapse-prevention service, built for the
Aflac Software Engineer III role profile (Java, Spring Boot style REST APIs, SQL/JDBC
billing domain, JUnit/Maven style testing). Implemented in **pure Java 21 with the JDK
only** — no Maven, no external dependencies — so it builds and tests anywhere a JDK is
installed.

## What it does

- **Premium schedules** — generates monthly (12), quarterly (4) or annual (1) installment
  schedules with exact cent math. Every installment except the last is
  `annualPremium / n` (integer division); the final installment absorbs the remainder,
  so the schedule always sums **exactly** to the annual premium, even for odd cent
  amounts (e.g. $1,000.01/year monthly = 11 × 8333¢ + 1 × 8338¢).
- **Policy lifecycle state machine** — `ACTIVE → GRACE_PERIOD → LAPSED → ACTIVE`
  (reinstatement) or `→ TERMINATED`:
  - A missed installment moves the policy to grace the day **after** its due date;
    the grace period lasts 30 days.
  - A payment on/before the grace end returns the policy to `ACTIVE`.
  - After grace ends the policy lapses; it can be reinstated within 90 days of the
    lapse date by paying the **back premiums due** (every installment that came due
    from the missed due date through the reinstatement date).
  - After the reinstatement window the policy is `TERMINATED`.
  - Invalid transitions (e.g. reinstating an ACTIVE policy, paying a LAPSED policy)
    are rejected with `IllegalStateException`.
- **Payment retry schedule** — exactly 3 attempts at fixed backoff offsets of
  +1, +3 and +7 days from the first failure.
- **Lapse risk report** — ACTIVE policies whose next unpaid installment falls due
  within the next N days, with the projected grace start (due date + 1) and amount due.
- **Determinism** — all dates are explicit inputs; core logic never reads the wall
  clock, so every rule is reproducibly testable.

## REST API (JDK `com.sun.net.httpserver`, in-memory store)

| Endpoint | Description |
|---|---|
| `POST /v1/policies` | Create a policy: `{"id","holderName","annualPremiumCents","mode","startDate"}` → 201 with the full schedule |
| `POST /v1/payments` | Record an installment payment: `{"policyId","amountCents","paymentDate"}` → 200, or 409 on an invalid state transition |
| `GET /v1/policies/{id}` | Fetch a policy and its schedule (404 if unknown) |
| `GET /v1/lapse-risk?asOf=YYYY-MM-DD&days=N` | Lapse risk report as of a date |
| `GET /health` | `{"status":"ok"}` |

## Build & test

```bash
./build.sh
```

`build.sh` compiles `src/` + `test/` with `javac`, runs the hand-rolled test harness
(`TestMain`, PASS/FAIL per check, non-zero exit on any failure), then starts the real
server and smoke-tests every endpoint with curl.

Current results: **39/39 checks pass** — 33 harness checks (schedule math in all 3
modes including odd cents, grace timing, lapse timing, reinstatement back premiums,
grace payment recovery, retry schedule, invalid-transition rejection, lapse risk
report) + 6 HTTP smoke checks.

Run the server standalone:

```bash
javac -d out $(find src -name '*.java')
java -cp out policypulse.Main 8080   # port argument, or $PORT
```

## Layout

```
src/policypulse/   BillingMode, PremiumSchedule, Policy, PolicyStatus,
                   RetrySchedule, LapseRiskReport, InMemoryPolicyStore,
                   PolicyPulseServer, Main, Json
test/policypulse/  TestMain (hand-rolled harness)
build.sh           compile + harness + curl HTTP smoke
```

## Honest limits

- **In-memory store only** — policies vanish on restart; no database, no JDBC, no
  persistence. The store is a synchronized map behind an interface-shaped class, so a
  JDBC implementation could replace it, but none exists today.
- **Simplified billing rules** — fixed 30-day grace and 90-day reinstatement windows
  for every policy; no partial payments, no late fees, no refunds, no proration,
  no policy riders or product-specific rules. Payments must match the next
  installment amount exactly and are applied strictly in schedule order.
- **No real payment rails** — payments are recorded amounts, not charges; the retry
  schedule computes dates only and never attempts a charge. No payment provider,
  no ACH/card integration, no webhooks.
- **Dates are inputs** — nothing is scheduled automatically; missed payments, lapses
  and terminations happen only when a caller passes the relevant `asOf` date. There
  is no background job, clock or notification system.
- **Hand-rolled JSON** — request parsing is regex-based field extraction for the
  documented flat payloads; it is not a general JSON parser. No authentication,
  authorization, validation beyond required fields, or TLS.
- **Not Spring Boot** — the REST layer uses the JDK built-in HttpServer to keep the
  build dependency-free; the domain code is framework-free and would port directly
  into Spring controllers/services.
