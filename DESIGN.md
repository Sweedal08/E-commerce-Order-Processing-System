# DESIGN - E-commerce Order Processing System

## 1. Mental model

The backend behind a checkout button. A customer clicks "Buy"; the system must
answer four correctness questions in order:

1. Is it in stock, and can two people really not buy the same last unit?
2. Is the order allowed to be in the state I'm about to put it in?
3. If the payment request is retried, is the customer charged twice?
4. If a side effect (email, event) fails after the database commit, is anything lost?

This project implements each question as a small, testable mechanism rather than
a framework pile. PostgreSQL and Kafka are simulated in-process so the code stays
`javac`-only, but every mechanism mirrors what you would do with a real database
and a real broker.

```
 OrderService.placeOrder()
   |  1. reserve each line via optimistic-lock CAS (per-product)
   |  2. on any failure: release already-reserved lines (compensation)
   |  3. create Order row + append ORDER_PLACED to the outbox (one "tx")
   v
 OutboxPublisher.publishPending()   (retried independently, never lost)
   |
   v
 EventBus  -->  NotificationService (email stub), dashboard event log
```

## 2. Components

| Class | Responsibility |
|---|---|
| `Product` | catalog row: name, price, `stock`, `version` (optimistic lock column). |
| `Order` / `OrderItem` | order row + snapshot of what was bought (name + price copied at purchase time). |
| `Payment` | one row per idempotency key: amount, status, `attempts`. |
| `StockManager` | optimistic reserve/release: read version -> CAS -> decrement + bump version. |
| `OrderService` | placeOrder (reserve all or release all), transition, cancel (release + event). |
| `StateMachine` | the only thing allowed to change `Order.status`; rejects invalid jumps. |
| `PaymentService` | idempotent charge: same key -> same result, never two charges. |
| `IdempotencyStore` | key -> payment result; also stores a per-key lock to serialize races. |
| `Outbox` / `OutboxPublisher` | events written in the same "tx" as the order, published later, marked done. |
| `EventBus` | simulated Kafka topic (`orders`); fan-out + a bounded recent-event log. |
| `NotificationService` | subscriber that prints "would send email" - proves decoupling. |

## 3. Optimistic locking vs pessimistic locking (and why optimistic)

Two buyers race for the last unit. A pessimistic approach locks the product row
for the whole read-check-update (`SELECT ... FOR UPDATE`), then updates. It is
correct but slow: everyone must wait in line even when there is plenty of stock,
and it risks lock-contention as the catalog grows.

Optimistic locking instead does:

```
1. read:  snapshot = (stock, version)
2. update: UPDATE products
           SET stock = stock - :qty, version = version + 1
           WHERE id = :id AND version = :snapshotVersion AND stock >= :qty
3. if 0 rows updated -> someone changed it first -> retry, or reject
```

No locks are held while thinking - only the atomic compare-and-set matters. Under
low contention almost everyone wins on the first try; under contention exactly one
writer wins and the rest retry or see a safe "out of stock".

The Java mirror is in `StockManager.tryReserve`:

```
expected = product.version          // optimistic read, no lock held
synchronized (productLock) {        // stands in for the single-row atomic UPDATE
    if (product.version != expected) return VERSION_CONFLICT;  // "0 rows updated"
    if (product.stock < qty)         return OUT_OF_STOCK;
    product.stock -= qty;
    product.version++;
    return OK;
}
```

The two return values mirror the real outcomes: `VERSION_CONFLICT` -> the caller
retries with a fresh snapshot (`placeOrderWithRetry`); `OUT_OF_STOCK` -> the caller
rejects the order. A small configurable delay between the read and the CAS widens
the race window so tests can *prove* the version-conflict path fires instead of
merely serializing (see `last-unit-race` and `load-test-no-oversell`).

Every mutation bumps `version`, so a release is also visible as a conflict - no
update can silently overwrite a newer state.

## 4. Order state machine

Statuses and allowed transitions:

```
 PLACED  -->  PAYMENT_PENDING  -->  PAID  -->  SHIPPED  -->  DELIVERED
    |              |                |
    +--------------+----------------+--> CANCELLED   (terminal)
```

| From | To |
|---|---|
| `PLACED` | `PAYMENT_PENDING`, `CANCELLED` |
| `PAYMENT_PENDING` | `PAID`, `CANCELLED` |
| `PAID` | `SHIPPED`, `CANCELLED` |
| `SHIPPED` | `DELIVERED` |
| `DELIVERED`, `CANCELLED` | (terminal) |

`StateMachine.transition` is the single choke point that mutates `Order.status`,
so the invariant "no invalid jump is ever persisted" is enforced in one place and
can be exhaustively unit-tested (`PLACED -> SHIPPED` throws; the order stays
`PLACED`). Payments move `PLACED -> PAYMENT_PENDING -> PAID`; a failed payment
moves `PLACED -> PAYMENT_PENDING -> CANCELLED` before releasing stock.

## 5. Idempotent payment processing (no double charges)

Problem: the payment gateway call times out. The client retries. If the retry
re-runs the charge, the customer is billed twice.

Solution: every payment attempt carries an `idempotencyKey`. `PaymentService`
checks the key store before charging:

```
synchronized (lockFor(key)) {          // serializes concurrent same-key attempts
    if (has(key)) return storedResult; // retry: replay, do NOT charge again
    payment = charge(...);             // simulate gateway call (may fail)
    store(key, payment);               // remember success OR failure
    ...apply order transitions + outbox...
}
```

Details that matter:

- The lock on the key prevents the TOCTOU race: two threads presenting the same
  key cannot both pass the `has(key)` check before either stores (verified by
  `concurrent-same-key-single-charge`).
- A *failed* charge is stored too, so a retry of the same key replays the failure
  instead of trying to charge again.
- `Payment.attempts` counts how many times a key was presented, so a replayed
  retry is visible (`attempts=2`, but exactly one `Payment` row and one charge).

## 6. Events, decoupling, and the outbox

When an order is placed/paid/cancelled, other systems (email, warehouse) should
react without the order service calling them directly. `OrderService` publishes
`ShopEvent`s onto a topic bus (`orders`), and `NotificationService` subscribes and
logs "would send email" - a stub that could become any external consumer. Ordering
logic knows nothing about email, and email never blocks the checkout.

The outbox solves the harder problem: *event delivery must survive a crash between
the database commit and the Kafka publish.* The classic failure is:

1. `COMMIT` the order row
2. publish to Kafka -> broker down -> the event is gone forever

The outbox pattern: the event row is written in the **same transaction** as the
order row (here: inside the same `Tx` critical section). `OutboxPublisher`
drains `PENDING` rows, publishes them, and only then marks them `PUBLISHED`. If
the publish fails, the row simply stays `PENDING` and the next drain delivers it
- at-least-once delivery, exactly-once-ish effects at the consumers. `outbox` ->
`outbox-publish-failure-no-loss` test proves the event is not lost and not
delivered twice after recovery.

## 7. Failure handling and rollback

| Failure point | Recovery |
|---|---|
| Line out of stock mid-order | already-reserved lines are released, order rejected (`rollback`). |
| Payment fails after reservation | order -> `CANCELLED`, every line's stock released (`STOCK_RELEASED` event), event published. |
| Kafka publish fails after DB commit | outbox row stays `PENDING`, retried on next drain. |
| Order cancelled by customer | stock released, `ORDER_CANCELLED` event published. |

Compensation is the pattern: reserve, and on any later failure *undo exactly what
you reserved* - never "best effort".

## 8. Concurrency notes

- Per-product locks (`StockManager`) are acquired only inside `StockManager`; the
  order "transaction" mutex (`Tx`) is acquired only in `OrderService` /
  `PaymentService`. Lock order is fixed (order tx first, product locks second),
  so there is no deadlock path between the two.
- All stores are `ConcurrentHashMap`-backed; version bumps and stock arithmetic
  are protected by the per-record lock, so no atomicity gap exists between the
  read and the write.
- Throughput is intentionally not the goal of this simulation - the goal is to
  demonstrate the *mechanisms*; `load-test-no-oversell` asserts the invariant
  (200 buyers / 50 stock -> 50 orders, stock 0) rather than raw speed.

## 9. What a real deployment would change

The mechanisms are the same; only the plumbing gets heavier: Spring Boot /
JPA replaces the plain stores, PostgreSQL supplies real row-level atomicity for
`UPDATE ... WHERE version = ?`, Kafka replaces `EventBus`, and a real gateway
replaces `PaymentService.charge`. Every class in this project maps 1:1 onto a
production component, which is what makes it a useful interview artifact.