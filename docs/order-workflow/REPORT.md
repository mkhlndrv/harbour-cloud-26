# Order-ahead workflow — design report

## 1. Engine choice and justification

**Chosen engine: Temporal (Java SDK).**

| Engine | Why / why not for this task |
|---|---|
| **Temporal** ✅ | The actively-developed successor to Cadence with the same durable-code model. Its Java SDK drops straight into this Spring/Java repo and calls the hw1 Payments API directly. Signals, queries, timers, retries-with-backoff and child workflows are first-class. Two practical wins decided it: a single-binary local dev server (`temporal server start-dev`) and a **time-skipping test framework**, which is how F1–F6 are verified here as fast, deterministic unit tests. |
| Cadence | Same programming model, but heavier to run locally (needs Cassandra/MySQL and the server) and less momentum than Temporal. Temporal is a drop-in conceptual equivalent, so we get the same design with a lighter dev loop. |
| AWS Step Functions | A declarative JSON state machine — easy to visualise, but it pushes the real logic into Lambdas/workers and does not fit a Java service cleanly. No in-process time-skipping unit testing of the whole state machine, which is exactly what this assignment rewards. |
| Azure Durable Functions | Same durable-code idea on Azure serverless; a fine comparison point, but off-platform for a Java/Spring codebase. |

The trade-off we accept by choosing a durable-code engine: the **determinism constraint** (next section). In return we express a genuinely long-running, branchy process in ordinary Java instead of scattering it across declarative states and Lambdas.

## 2. Determinism

Temporal makes the workflow durable by **event sourcing + replay**: every decision the workflow makes is recorded in a history, and after any crash, deploy, or worker restart the workflow code is *re-executed from the start* against that history until it catches up to where it was. For replay to land in the same place, the workflow code must be **deterministic** — given the same history it must issue the same commands.

Concretely, in this codebase:

- **All side effects are activities.** HTTP to the Payments API, inventory, notifications, loyalty, clocks, UUIDs — every non-deterministic or I/O operation lives in `OrderActivitiesImpl`. Activities run once; their results are written to history and replayed from there, not re-run.
- **The workflow uses only deterministic primitives:** `Workflow.await`, Temporal timers (`SUBSTITUTION_DEADLINE`, `BREW_SLA`, `PICKUP_TIMEOUT`), signal handlers, the query handler, and pure computation. No `System.currentTimeMillis`, no `new Random()`/`UUID.randomUUID()`, no direct network or disk, no background threads.
- **The idempotency key is `Workflow.getInfo().getWorkflowId()`** — stable across retries *and* replays, so it never changes value between runs.

This is precisely what makes **F6 (worker crash mid-order)** safe: on restart the workflow replays its history to the exact step it was on and continues; completed activities are not repeated, and an in-flight payment is retried under the *same* idempotency key, so the idempotent Payments API records **exactly one charge**.

## 3. Idempotency

The payment activity sends `Idempotency-Key: <workflowId>` to `POST /api/v1/payments`. The hw1 service keys stored payments on `(Store-Id, Idempotency-Key)` and returns `200` (echoing the original) for a repeat instead of `201`. So:

- **F1** (timeout → retried by Temporal) — every retry carries the same key ⇒ one charge.
- **F6** (crash → activity re-executed on resume) — same key ⇒ one charge.

`takePayment` distinguishes failure kinds: a declined card / 4xx is thrown as a **non-retryable** `PaymentDeclined` (no retries → straight to compensation, F2); a timeout / 5xx is a plain exception that Temporal **retries with backoff** (F1).

## 4. Compensation and cancellation policy

There is no automatic business rollback — the engine gives durability, not undo. Compensation is **stage-aware**, driven by three facts the workflow tracks: `reservationId` (inventory held?), `paymentId` (charged?), and `drinksMade` (drinks produced and therefore consumable?).

- `releaseInventory` runs **only if** inventory was reserved **and** the drinks were not yet made (otherwise the beans/milk are already used — that is *waste*, not a release).
- `refundPayment` runs **only if** a charge exists. It is idempotent.

| Off-ramp | Trigger | Compensation | Terminal state |
|---|---|---|---|
| Validation fails | unknown coffee / store closed | none (nothing reserved or charged) | `FAILED` |
| **F2** payment declined | non-retryable `PaymentDeclined` | release inventory (reserved, not made); **no** refund (no charge); **no** loyalty | `FAILED` |
| **F3** out of stock | reserve fails → substitution offered; declined or deadline passes | release any reservation; refund any charge (none at this pre-payment stage) | `CANCELLED` |
| **F4** customer cancels | `cancel()` before drinks made | refund (if paid) + release inventory | `CANCELLED` |
| **F4′** customer cancels | `cancel()` after drinks made | refund (goodwill); **waste** (no release) | `CANCELLED` |
| **F5** never collected | pickup-expiry timer | refund per waste policy; **waste** (no release) | `ABANDONED` |
| Brew too slow | brew-SLA timer | **escalate** — comp the customer + notify the manager, then keep waiting (not a terminal state) | stays `BREWING` |

## 5. F1–F6 → mechanism → test

| # | Scenario | Mechanism | Test |
|---|---|---|---|
| F1 | payment times out then succeeds | activity retry with backoff; one charge via idempotency key | `f1_paymentRetriesThenSucceeds` |
| F2 | payment permanently declined | non-retryable failure → release + FAILED, no loyalty | `f2_paymentDeclined` |
| F3 | item out of stock | substitution offer + deadline timer; accept retries, decline/timeout cancels | `f3_outOfStock_declined`, `f3_outOfStock_timeout`, `f3_outOfStock_accepted` |
| F4 | cancel before drinks made | `cancel` signal → refund + release | `f4_cancelBeforeDrinksMade` |
| F5 | never collected | pickup-expiry timer → ABANDONED + refund | `f5_neverCollected` |
| F6 | worker crash mid-order | deterministic replay + idempotent payment ⇒ no double charge | `f6_noDoubleChargeAcrossRetries` (property) + live demo in the README |

All run on Temporal's time-skipping test environment, so the 2-/10-/30-minute timers fire instantly and the whole suite is fast and deterministic.
