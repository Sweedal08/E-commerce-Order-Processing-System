package shop.app;

import shop.model.Order;
import shop.model.OrderStatus;
import shop.model.Product;
import shop.service.OrderService;
import shop.service.OrderService.PlaceResult;
import shop.service.PaymentService.PaymentResult;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class Demo {

    public static void main(String[] args) throws Exception {
        ShopContext ctx = new ShopContext(1_000_000);
        ctx.seed();

        System.out.println("==============================================================");
        System.out.println(" E-COMMERCE ORDER PROCESSING SYSTEM - demo");
        System.out.println("==============================================================");
        System.out.println();
        System.out.println("Seed catalog:");
        for (Product p : ctx.products.all()) {
            System.out.printf("  #%d %-22s %7.2f USD  stock=%d version=%d%n",
                    p.getId(), p.getName(), p.getPriceCents() / 100.0, p.getStock(), p.getVersion());
        }
        System.out.println();

        section("1. Two customers race for the last 4K Monitor (stock = 1)");
        raceLastUnit(ctx);

        section("2. Idempotent payment - retry with the same key does not double-charge");
        idempotentPayment(ctx);

        section("3. Order lifecycle: PAID -> SHIPPED -> DELIVERED");
        Order order = ctx.orderService.get(1);
        System.out.println("  " + order.getId() + " is " + order.getStatus());
        ctx.orderService.transition(order.getId(), OrderStatus.SHIPPED);
        System.out.println("  transition SHIPPED -> " + ctx.orderService.get(1).getStatus());
        ctx.orderService.transition(order.getId(), OrderStatus.DELIVERED);
        System.out.println("  transition DELIVERED -> " + ctx.orderService.get(1).getStatus());
        System.out.println();

        section("4. An invalid transition is rejected (SHIPPED -> PLACED)");
        try {
            ctx.orderService.transition(order.getId(), OrderStatus.PLACED);
        } catch (Exception e) {
            System.out.println("  rejected: " + e.getMessage());
        }
        System.out.println();

        section("5. Cancel a fresh order releases its stock back");
        OrderService.RequestItem cable = new OrderService.RequestItem(4, 2);
        PlaceResult toCancel = ctx.orderService.placeOrder("c9", List.of(cable));
        int before = ctx.stock.stockOf(4);
        ctx.orderService.cancel(toCancel.order().getId(), "changed my mind");
        System.out.println("  USB-C Cable stock before=" + before + " after=" + ctx.stock.stockOf(4)
                + " order status=" + ctx.orderService.get(toCancel.order().getId()).getStatus());
        System.out.println();

        section("6. Payment failure rolls back: stock released, order CANCELLED");
        ctx.paymentService.setFailCharges(true);
        PlaceResult doomed = ctx.orderService.placeOrder("c10", List.of(new OrderService.RequestItem(2, 1)));
        int kbBefore = ctx.stock.stockOf(2);
        PaymentResult pr = ctx.paymentService.process("key-fail-1", doomed.order().getId());
        System.out.println("  charge failed -> payment status=" + pr.payment().getStatus());
        System.out.println("  order status=" + ctx.orderService.get(doomed.order().getId()).getStatus());
        System.out.println("  Mechanical Keyboard stock before=" + kbBefore + " after=" + ctx.stock.stockOf(2));
        ctx.paymentService.setFailCharges(false);
        System.out.println();

        section("7. Outbox - events committed with the order, published separately");
        System.out.println("  outbox rows total=" + ctx.outbox.total() + " pending=" + ctx.outbox.pendingCount());
        int published = ctx.publisher.publishPending();
        System.out.println("  publishPending() -> " + published + " published, remaining pending=" + ctx.outbox.pendingCount());
        System.out.println();
        System.out.println("  notifications service said:");
        System.out.println("    emails sent: " + ctx.notifications.getEmailsSent());
        System.out.println();

        section("8. Outbox survives a Kafka failure (event is not lost)");
        ctx.publisher.setFailPublish(true);
        PlaceResult lost = ctx.orderService.placeOrder("c11", List.of(new OrderService.RequestItem(4, 3)));
        System.out.println("  placed order " + lost.order().getId() + " while publisher is down");
        ctx.publisher.publishPending();
        System.out.println("  attempt while down -> pending=" + ctx.outbox.pendingCount());
        ctx.publisher.setFailPublish(false);
        ctx.publisher.publishPending();
        System.out.println("  after Kafka recovers -> pending=" + ctx.outbox.pendingCount()
                + " (event was delivered, nothing lost)");
        System.out.println();

        System.out.println("==============================================================");
        System.out.println("  totals: orders=" + ctx.orders.size()
                + " paid=" + ctx.orderService.countByStatus(OrderStatus.PAID)
                + " shipped=" + ctx.orderService.countByStatus(OrderStatus.SHIPPED)
                + " delivered=" + ctx.orderService.countByStatus(OrderStatus.DELIVERED)
                + " cancelled=" + ctx.orderService.countByStatus(OrderStatus.CANCELLED));
        System.out.println("  charges recorded=" + ctx.paymentService.chargeCount()
                + " payments=" + ctx.paymentService.paymentCount()
                + " outbox published=" + ctx.publisher.getPublishedCount()
                + " emails sent=" + ctx.notifications.getEmailsSent());
        System.out.println("==============================================================");
    }

    private static void raceLastUnit(ShopContext ctx) throws InterruptedException {
        CountDownLatch start = new CountDownLatch(1);
        int n = 8;
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicReference<String> loserReason = new AtomicReference<>();
        for (int i = 0; i < n; i++) {
            String customer = "race-" + i;
            Thread t = new Thread(() -> {
                try {
                    start.await();
                } catch (InterruptedException ignored) {
                    return;
                }
                PlaceResult r = ctx.orderService.placeOrderWithRetry(customer, List.of(new OrderService.RequestItem(3, 1)), 50);
                if (r.ok()) {
                    winners.incrementAndGet();
                } else {
                    rejected.incrementAndGet();
                    loserReason.set(r.reason());
                }
            });
            t.start();
        }
        start.countDown();
        TimeUnit.SECONDS.sleep(2);
        Product monitor = ctx.products.get(3);
        System.out.println("  " + n + " customers, stock=1 -> winners=" + winners.get() + " rejected=" + rejected.get());
        System.out.println("  monitor stock now=" + monitor.getStock());
        System.out.println("  rejected reason: " + loserReason.get());
        System.out.println("  orders created for the monitor: " + ctx.orders.all().stream()
                .filter(o -> o.getCustomerId().startsWith("race-")).count());
        System.out.println();
    }

    private static void idempotentPayment(ShopContext ctx) {
        Order order = ctx.orderService.get(1);
        System.out.println("  order " + order.getId() + " total=" + order.getTotalCents() / 100.0 + " USD");
        PaymentResult first = ctx.paymentService.process("pay-key-1", order.getId());
        PaymentResult second = ctx.paymentService.process("pay-key-1", order.getId());
        System.out.println("  first attempt:  replayed=" + first.replayed() + " status=" + first.payment().getStatus());
        System.out.println("  retried attempt (network hiccup): replayed=" + second.replayed()
                + " attempts=" + second.payment().getAttempts());
        System.out.println("  payment rows=" + ctx.payments.size() + " charges=" + ctx.paymentService.chargeCount()
                + " -> customer was charged exactly once");
        System.out.println("  order status=" + ctx.orderService.get(order.getId()).getStatus());
        System.out.println();
    }

    private static void section(String title) {
        System.out.println("--- " + title);
    }
}
