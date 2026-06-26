# Order-ahead state machine

One `OrderWorkflow` instance per order. Solid edges are the happy path; the
others are the failure off-ramps (F2–F5). Square-bracketed text is the
compensation that runs on that edge.

```mermaid
stateDiagram-v2
    [*] --> PLACED
    PLACED --> VALIDATED: validateAndPrice
    VALIDATED --> FAILED: invalid order (non-retryable)

    VALIDATED --> INVENTORY_RESERVED: reserveInventory OK
    VALIDATED --> AWAITING_SUBSTITUTION: out of stock (F3)
    AWAITING_SUBSTITUTION --> INVENTORY_RESERVED: substitution accepted
    AWAITING_SUBSTITUTION --> CANCELLED: declined / deadline (F3)

    INVENTORY_RESERVED --> PAID: takePayment OK (retried, idempotent — F1)
    INVENTORY_RESERVED --> FAILED: payment declined (F2) [release inventory]
    INVENTORY_RESERVED --> CANCELLED: cancel (F4) [release inventory]

    PAID --> BREWING: hand ticket to barista
    PAID --> CANCELLED: cancel (F4) [refund + release]

    BREWING --> BREWING: brew-SLA breached -> escalate (comp + notify manager)
    BREWING --> READY: all drinks ready (drinkReady signals)
    BREWING --> CANCELLED: cancel (F4) [refund + release]

    READY --> COLLECTED: customerCollected
    READY --> ABANDONED: pickup timer fires (F5) [refund, drinks wasted]
    READY --> CANCELLED: cancel [refund, drinks wasted]

    COLLECTED --> COMPLETED: accrueLoyalty
    COMPLETED --> [*]
    FAILED --> [*]
    CANCELLED --> [*]
    ABANDONED --> [*]
```

### External inputs

| Kind | Name | Drives |
|---|---|---|
| Signal | `baristaStarted()` | barista picked up the ticket |
| Signal | `drinkReady(i)` | each drink marked ready; all ready → `READY` |
| Signal | `customerCollected()` | pickup |
| Signal | `cancel()` | customer cancels (any time) |
| Signal | `substitutionResponse(bool)` | accept/decline an out-of-stock substitution |
| Query | `getState()` | current status without touching a DB |
| Timer | substitution deadline (2 min) | F3 |
| Timer | brew SLA (10 min) | escalate slow orders |
| Timer | pickup expiry (30 min) | F5 |
| Activity retry | payment backoff | F1 |
