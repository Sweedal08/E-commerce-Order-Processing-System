package shop.service;

import shop.events.EventBus;
import shop.events.EventType;
import shop.model.Order;
import shop.model.OrderItem;
import shop.model.OrderStatus;
import shop.model.Payment;
import shop.model.PaymentStatus;
import shop.store.IdempotencyStore;
import shop.store.OrderStore;
import shop.store.Outbox;
import shop.store.PaymentStore;

public final class PaymentService {

    public record PaymentResult(boolean replayed, Payment payment) {
    }

    private final IdempotencyStore idempotency;
    private final PaymentStore payments;
    private final OrderStore orders;
    private final StockManager stock;
    private final Outbox outbox;
    private final Tx tx;
    private volatile boolean failCharges;

    public PaymentService(IdempotencyStore idempotency, PaymentStore payments, OrderStore orders,
                          StockManager stock, Outbox outbox, Tx tx) {
        this.idempotency = idempotency;
        this.payments = payments;
        this.orders = orders;
        this.stock = stock;
        this.outbox = outbox;
        this.tx = tx;
    }

    public PaymentResult process(String idempotencyKey, long orderId) {
        synchronized (idempotency.lockFor(idempotencyKey)) {
            if (idempotency.has(idempotencyKey)) {
                Payment prior = idempotency.get(idempotencyKey);
                idempotency.noteAttempt(idempotencyKey);
                return new PaymentResult(true, prior);
            }
            Order order = orders.get(orderId);
            if (order == null) {
                throw new IllegalArgumentException("order " + orderId + " does not exist");
            }
            Payment payment = charge(idempotencyKey, orderId, order.getTotalCents());
            payments.add(payment);
            idempotency.put(idempotencyKey, payment);
            synchronized (tx.mutex) {
                if (payment.getStatus() == PaymentStatus.SUCCEEDED) {
                    StateMachine.transition(order, OrderStatus.PAYMENT_PENDING);
                    StateMachine.transition(order, OrderStatus.PAID);
                    outbox.append(EventType.ORDER_PAID, EventBus.TOPIC_ORDERS, orderId, OrderService.payload(order));
                } else {
                    StateMachine.transition(order, OrderStatus.PAYMENT_PENDING);
                    StateMachine.transition(order, OrderStatus.CANCELLED);
                    for (OrderItem item : order.getItems()) {
                        stock.release(item.getProductId(), item.getQty());
                    }
                    outbox.append(EventType.ORDER_CANCELLED, EventBus.TOPIC_ORDERS, orderId, OrderService.payload(order));
                    outbox.append(EventType.STOCK_RELEASED, EventBus.TOPIC_ORDERS, orderId, OrderService.payload(order));
                }
            }
            return new PaymentResult(false, payment);
        }
    }

    public Payment getByKey(String idempotencyKey) {
        return idempotency.get(idempotencyKey);
    }

    public long chargeCount() {
        return payments.all().stream().filter(p -> p.getStatus() == PaymentStatus.SUCCEEDED).count();
    }

    public long paymentCount() {
        return payments.size();
    }

    public void setFailCharges(boolean failCharges) {
        this.failCharges = failCharges;
    }

    private Payment charge(String idempotencyKey, long orderId, int amountCents) {
        PaymentStatus status = failCharges ? PaymentStatus.FAILED : PaymentStatus.SUCCEEDED;
        return new Payment(payments.nextId(), idempotencyKey, orderId, amountCents, status);
    }
}
