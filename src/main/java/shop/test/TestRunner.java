package shop.test;

import shop.app.ShopContext;
import shop.events.EventType;
import shop.model.Order;
import shop.model.OrderStatus;
import shop.model.Payment;
import shop.model.PaymentStatus;
import shop.model.Product;
import shop.service.IllegalTransitionException;
import shop.service.OrderService;
import shop.service.OrderService.PlaceResult;
import shop.service.PaymentService.PaymentResult;
import shop.service.ReserveResult;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

public final class TestRunner {

    public static void main(String[] args) throws Exception {
        List<Case> cases = new ArrayList<>();
        cases.add(new Case("place-order-happy-path", TestRunner::placeOrderHappyPath));
        cases.add(new Case("out-of-stock-rejected", TestRunner::outOfStockRejected));
        cases.add(new Case("last-unit-race-optimistic-lock", TestRunner::lastUnitRace));
        cases.add(new Case("load-test-no-oversell", TestRunner::loadTestNoOversell));
        cases.add(new Case("state-machine-happy-path", TestRunner::stateMachineHappyPath));
        cases.add(new Case("invalid-transition-rejected", TestRunner::invalidTransitionRejected));
        cases.add(new Case("cancel-releases-stock", TestRunner::cancelReleasesStock));
        cases.add(new Case("idempotent-retry-single-charge", TestRunner::idempotentRetrySingleCharge));
        cases.add(new Case("concurrent-same-key-single-charge", TestRunner::concurrentSameKeySingleCharge));
        cases.add(new Case("payment-failure-releases-stock", TestRunner::paymentFailureReleasesStock));
        cases.add(new Case("outbox-publish-failure-no-loss", TestRunner::outboxPublishFailureNoLoss));
        cases.add(new Case("notification-consumer-receives-events", TestRunner::notificationEvents));

        int pass = 0, fail = 0;
        for (Case c : cases) {
            try {
                c.run.run();
                pass++;
                System.out.println("  PASS  " + c.name);
            } catch (Throwable t) {
                fail++;
                System.out.println("  FAIL  " + c.name + " -> " + t);
                for (StackTraceElement e : t.getStackTrace()) {
                    if (e.getClassName().startsWith("shop.")) {
                        System.out.println("        at " + e);
                    }
                }
            }
        }
        System.out.println("\n" + pass + " passed, " + fail + " failed");
        if (fail > 0) {
            System.exit(1);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    private static void await(Supplier<Boolean> cond, long timeoutMillis, String what) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (cond.get()) {
                return;
            }
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        throw new AssertionError("timed out waiting for " + what);
    }

    private static ShopContext fresh(long contentionDelayNanos) {
        ShopContext ctx = new ShopContext(contentionDelayNanos);
        ctx.seed();
        return ctx;
    }

    // ---------- 1. happy path ----------

    private static void placeOrderHappyPath() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("alice", List.of(new OrderService.RequestItem(1, 2)));
        check(r.ok(), "order should be accepted");
        check(r.order().getStatus() == OrderStatus.PLACED, "new order should be PLACED");
        check(ctx.stock.stockOf(1) == 3, "stock should drop from 5 to 3");
        check(r.order().getTotalCents() == 2 * 2999, "total should be 2 x unit price");
        check(ctx.outbox.all().stream().anyMatch(row -> row.getEventType() == EventType.ORDER_PLACED),
                "ORDER_PLACED should be in the outbox");
    }

    // ---------- 2. out of stock ----------

    private static void outOfStockRejected() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("bob", List.of(new OrderService.RequestItem(1, 99)));
        check(!r.ok(), "order for more than stock should be rejected");
        check(ctx.orders.size() == 0, "no order row should be created");
        check(ctx.stock.stockOf(1) == 5, "stock should be untouched");
    }

    // ---------- 3. last unit race ----------

    private static void lastUnitRace() throws InterruptedException {
        ShopContext ctx = fresh(200_000);
        int n = 8;
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        AtomicReference<String> loserReason = new AtomicReference<>();
        for (int i = 0; i < n; i++) {
            String customer = "race-" + i;
            new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException ignored) {
                    return;
                }
                PlaceResult r = ctx.orderService.placeOrderWithRetry(customer,
                        List.of(new OrderService.RequestItem(3, 1)), 50);
                if (r.ok()) {
                    winners.incrementAndGet();
                } else {
                    loserReason.set(r.reason());
                }
            }).start();
        }
        start.countDown();
        await(() -> ctx.orders.all().stream().anyMatch(o -> o.getCustomerId().startsWith("race-")), 3000, "winner");
        TimeUnit.MILLISECONDS.sleep(500);
        check(winners.get() == 1, "exactly one customer should win the last unit, got " + winners.get());
        check(ctx.stock.stockOf(3) == 0, "stock should be 0");
        check(loserReason.get() != null && loserReason.get().contains("out of stock"),
                "losers should see a safe out-of-stock rejection, got: " + loserReason.get());
    }

    // ---------- 4. load test ----------

    private static void loadTestNoOversell() throws InterruptedException {
        ShopContext ctx = fresh(10_000);
        int stock = 50;
        int buyers = 200;
        ctx.products.add(new Product(99, "Load Item", 1000, stock));
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        for (int i = 0; i < buyers; i++) {
            String customer = "load-" + i;
            new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException ignored) {
                    return;
                }
                PlaceResult r = ctx.orderService.placeOrderWithRetry(customer,
                        List.of(new OrderService.RequestItem(99, 1)), 100);
                if (r.ok()) {
                    accepted.incrementAndGet();
                } else {
                    rejected.incrementAndGet();
                }
            }).start();
        }
        start.countDown();
        await(() -> accepted.get() + rejected.get() == buyers, 15000, "all buyers to finish");
        check(accepted.get() == stock, "exactly " + stock + " orders accepted, got " + accepted.get());
        check(ctx.stock.stockOf(99) == 0, "stock should be exactly 0, got " + ctx.stock.stockOf(99));
        long orders = ctx.orders.all().stream().filter(o -> o.getCustomerId().startsWith("load-")).count();
        check(orders == stock, "order rows must equal sold units, got " + orders);
    }

    // ---------- 5. state machine happy path ----------

    private static void stateMachineHappyPath() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("carol", List.of(new OrderService.RequestItem(2, 1)));
        Order o = r.order();
        ctx.paymentService.process("k1", o.getId());
        ctx.orderService.transition(o.getId(), OrderStatus.SHIPPED);
        ctx.orderService.transition(o.getId(), OrderStatus.DELIVERED);
        check(ctx.orderService.get(o.getId()).getStatus() == OrderStatus.DELIVERED, "order should be DELIVERED");
        check(o.getStatus() == OrderStatus.DELIVERED, "same Order object should be mutated");
    }

    // ---------- 6. invalid transition ----------

    private static void invalidTransitionRejected() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("dave", List.of(new OrderService.RequestItem(2, 1)));
        boolean threw = false;
        try {
            ctx.orderService.transition(r.order().getId(), OrderStatus.SHIPPED);
        } catch (IllegalTransitionException e) {
            threw = true;
        }
        check(threw, "PLACED -> SHIPPED must be rejected");
        check(ctx.orderService.get(r.order().getId()).getStatus() == OrderStatus.PLACED,
                "order must stay PLACED after a rejected transition");
    }

    // ---------- 7. cancel releases stock ----------

    private static void cancelReleasesStock() {
        ShopContext ctx = fresh(0);
        int before = ctx.stock.stockOf(1);
        PlaceResult r = ctx.orderService.placeOrder("erin", List.of(new OrderService.RequestItem(1, 2)));
        check(ctx.stock.stockOf(1) == before - 2, "stock should be reserved");
        ctx.orderService.cancel(r.order().getId(), "no thanks");
        check(ctx.stock.stockOf(1) == before, "stock should be fully restored after cancel");
        check(ctx.orderService.get(r.order().getId()).getStatus() == OrderStatus.CANCELLED,
                "order should be CANCELLED");
    }

    // ---------- 8. idempotent retry ----------

    private static void idempotentRetrySingleCharge() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("frank", List.of(new OrderService.RequestItem(2, 1)));
        PaymentResult first = ctx.paymentService.process("retry-key", r.order().getId());
        PaymentResult second = ctx.paymentService.process("retry-key", r.order().getId());
        check(!first.replayed(), "first call should charge");
        check(second.replayed(), "second call should replay, not charge");
        check(ctx.paymentService.paymentCount() == 1, "exactly one payment row");
        check(ctx.paymentService.chargeCount() == 1, "exactly one charge");
        check(second.payment().getAttempts() == 2, "attempts should reflect the retry");
        check(ctx.orderService.get(r.order().getId()).getStatus() == OrderStatus.PAID,
                "order should be PAID after first successful charge");
    }

    // ---------- 9. concurrent same-key ----------

    private static void concurrentSameKeySingleCharge() throws InterruptedException {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("grace", List.of(new OrderService.RequestItem(2, 1)));
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger charges = new AtomicInteger();
        AtomicInteger replays = new AtomicInteger();
        AtomicReference<Throwable> error = new AtomicReference<>();
        for (int i = 0; i < 2; i++) {
            new Thread(() -> {
                try {
                    start.await();
                    PaymentResult pr = ctx.paymentService.process("race-key", r.order().getId());
                    if (pr.replayed()) {
                        replays.incrementAndGet();
                    } else {
                        charges.incrementAndGet();
                    }
                } catch (Throwable t) {
                    error.set(t);
                }
            }).start();
        }
        start.countDown();
        await(() -> charges.get() + replays.get() == 2, 3000, "both payment attempts");
        check(error.get() == null, "no payment attempt should throw");
        check(charges.get() == 1, "exactly one thread should charge, got " + charges.get());
        check(replays.get() == 1, "the other thread should replay");
        check(ctx.paymentService.paymentCount() == 1, "one payment row");
        check(ctx.paymentService.chargeCount() == 1, "one charge");
    }

    // ---------- 10. payment failure rolls back ----------

    private static void paymentFailureReleasesStock() {
        ShopContext ctx = fresh(0);
        ctx.paymentService.setFailCharges(true);
        int before = ctx.stock.stockOf(2);
        PlaceResult r = ctx.orderService.placeOrder("heidi", List.of(new OrderService.RequestItem(2, 1)));
        PaymentResult pr = ctx.paymentService.process("fail-key", r.order().getId());
        check(pr.payment().getStatus() == PaymentStatus.FAILED, "charge should fail");
        check(ctx.orderService.get(r.order().getId()).getStatus() == OrderStatus.CANCELLED,
                "order should be CANCELLED after payment failure");
        check(ctx.stock.stockOf(2) == before, "reserved stock must be released, got " + ctx.stock.stockOf(2));
        check(ctx.outbox.all().stream().anyMatch(row -> row.getEventType() == EventType.STOCK_RELEASED),
                "STOCK_RELEASED event should be in the outbox");
        ctx.paymentService.setFailCharges(false);
    }

    // ---------- 11. outbox survives publish failure ----------

    private static void outboxPublishFailureNoLoss() {
        ShopContext ctx = fresh(0);
        ctx.publisher.setFailPublish(true);
        PlaceResult r = ctx.orderService.placeOrder("ivan", List.of(new OrderService.RequestItem(4, 1)));
        int attempted = ctx.publisher.publishPending();
        check(attempted == 0, "nothing should publish while broker is down");
        check(ctx.outbox.pendingCount() == 1, "the event must remain pending");
        check(ctx.notifications.getEmailsSent() == 0, "no email while broker is down");
        ctx.publisher.setFailPublish(false);
        int published = ctx.publisher.publishPending();
        check(published == 1, "one event published after recovery");
        check(ctx.outbox.pendingCount() == 0, "outbox should drain");
        check(ctx.notifications.getEmailsSent() == 1, "notification delivered exactly once");
    }

    // ---------- 12. notification consumer ----------

    private static void notificationEvents() {
        ShopContext ctx = fresh(0);
        PlaceResult r = ctx.orderService.placeOrder("judy", List.of(new OrderService.RequestItem(1, 1)));
        ctx.publisher.publishPending();
        ctx.paymentService.process("n-key", r.order().getId());
        ctx.publisher.publishPending();
        ctx.orderService.transition(r.order().getId(), OrderStatus.SHIPPED);
        ctx.publisher.publishPending();
        ctx.orderService.transition(r.order().getId(), OrderStatus.DELIVERED);
        ctx.publisher.publishPending();
        check(ctx.notifications.getEmailsSent() == 4,
                "one notification per lifecycle event, got " + ctx.notifications.getEmailsSent());
        check(ctx.publisher.getPublishedCount() == 4, "four outbox rows published");
    }

    private record Case(String name, RunnableThrowing run) {
    }

    @FunctionalInterface
    private interface RunnableThrowing {
        void run() throws Exception;
    }
}
