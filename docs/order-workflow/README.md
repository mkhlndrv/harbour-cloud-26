# Order-ahead fulfillment workflow (HW4)

A durable Temporal workflow that orchestrates a StarHarbour mobile order from
"placed" to "collected" — payment, inventory, a human barista (signals), push
notifications, timers, and compensation — surviving crashes and restarts.

- **Design & rationale:** [`REPORT.md`](REPORT.md) (engine choice, determinism, compensation policy)
- **State machine:** [`state-diagram.md`](state-diagram.md)
- **Code:** [`src/main/java/space/harbour/cloud/orders/`](../../src/main/java/space/harbour/cloud/orders)
- **F1–F6 tests:** [`OrderWorkflowTest`](../../src/test/java/space/harbour/cloud/orders/OrderWorkflowTest.java)

## Verify the scenarios with no server (recommended first step)

The whole F1–F6 suite runs on Temporal's in-memory, time-skipping test
environment — no Temporal server, no Docker, the 2/10/30-minute timers fire
instantly:

```bash
./gradlew test
```

Each scenario maps to a named test in `OrderWorkflowTest` (see the table in
`REPORT.md`).

## Run it live

You need three processes (three terminals).

### 1. Temporal server

Simplest — the single-binary dev server (UI at <http://localhost:8233>):

```bash
brew install temporal          # or see https://docs.temporal.io/cli
temporal server start-dev
```

Or via Docker:

```bash
docker compose -f compose.temporal.yaml up      # Temporal + Postgres + UI (8233)
```

### 2. The hw1 Payments service

The payment activity calls it through Toxiproxy (port 9091) so we can inject
network faults for F1:

```bash
./gradlew bootRun
```

### 3. The order worker

```bash
./gradlew orderWorker
# uses TEMPORAL_TARGET (default 127.0.0.1:7233) and PAYMENTS_BASE_URL
# (default http://localhost:9091, i.e. through Toxiproxy)
```

## Trigger each scenario

Start an order; it prints a `workflowId` you then signal.

**Happy path**

```bash
./gradlew orderCli --args="start LATTE:2 COLD_BREW:1"
# -> workflowId=order-...
./gradlew orderCli --args="signal <workflowId> ready 0"
./gradlew orderCli --args="signal <workflowId> ready 1"
./gradlew orderCli --args="signal <workflowId> ready 2"
./gradlew orderCli --args="signal <workflowId> collected"
./gradlew orderCli --args="status <workflowId>"      # COMPLETED
```

**F1 — payment times out repeatedly, then succeeds (exactly one charge)**

```bash
# inject a 6s latency on the Payments proxy (> the 3s activity timeout)
curl -s -XPOST localhost:8474/proxies/spring-boot-app/toxics \
  -d '{"name":"slow","type":"latency","attributes":{"latency":6000}}'
./gradlew orderCli --args="start LATTE:1"            # watch the worker log retry with backoff
# remove the toxic; the next retry succeeds
curl -s -XDELETE localhost:8474/proxies/spring-boot-app/toxics/slow
# the Payments UI (http://localhost:8080) shows exactly ONE payment for this order
```

**F2 — payment permanently declined**

```bash
./gradlew orderCli --args="start LATTE:1 --card decline-1"   # -> FAILED, inventory released, no loyalty
```

**F3 — item out of stock (substitution)**

```bash
# restart the worker with an item forced out of stock:
OUT_OF_STOCK=COLD_BREW ./gradlew orderWorker
./gradlew orderCli --args="start LATTE:1 COLD_BREW:1"        # -> AWAITING_SUBSTITUTION
./gradlew orderCli --args="signal <workflowId> substitution accept"   # proceeds
#   or 'substitution decline', or send nothing -> deadline timer cancels + refunds
```

**F4 — customer cancels before the drinks are made**

```bash
./gradlew orderCli --args="start LATTE:2"
./gradlew orderCli --args="signal <workflowId> cancel"      # -> CANCELLED, refund + release
```

**F5 — customer never collects**

```bash
./gradlew orderCli --args="start LATTE:1"
./gradlew orderCli --args="signal <workflowId> ready 0"     # now just wait
# after the 30-min pickup timer -> ABANDONED + refund
# (in the Temporal UI you can also skip time; tests cover this instantly)
```

**F6 — worker crashes mid-order (durability)**

```bash
./gradlew orderCli --args="start LATTE:1"
./gradlew orderCli --args="signal <workflowId> ready 0"
# kill the worker (Ctrl-C in its terminal) AFTER the payment line in the log
./gradlew orderWorker                                       # restart it
./gradlew orderCli --args="signal <workflowId> collected"  # workflow resumed from history -> COMPLETED
# the Payments UI still shows exactly ONE charge (idempotency key = workflowId)
```

Query any order at any time:

```bash
./gradlew orderCli --args="status <workflowId>"
```
