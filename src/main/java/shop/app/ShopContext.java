package shop.app;

import shop.events.EventBus;
import shop.events.NotificationService;
import shop.model.Product;
import shop.service.OrderService;
import shop.service.OutboxPublisher;
import shop.service.PaymentService;
import shop.service.StockManager;
import shop.service.Tx;
import shop.store.IdempotencyStore;
import shop.store.OrderStore;
import shop.store.Outbox;
import shop.store.PaymentStore;
import shop.store.ProductStore;

public final class ShopContext {

    public ProductStore products;
    public OrderStore orders;
    public PaymentStore payments;
    public IdempotencyStore idempotency;
    public Outbox outbox;
    public EventBus bus;
    public StockManager stock;
    public OrderService orderService;
    public PaymentService paymentService;
    public OutboxPublisher publisher;
    public NotificationService notifications;

    public ShopContext(long contentionDelayNanos) {
        build(contentionDelayNanos);
    }

    private void build(long contentionDelayNanos) {
        products = new ProductStore();
        orders = new OrderStore();
        payments = new PaymentStore();
        idempotency = new IdempotencyStore();
        outbox = new Outbox();
        bus = new EventBus(500);
        stock = new StockManager(products, contentionDelayNanos);
        Tx tx = new Tx();
        orderService = new OrderService(products, orders, stock, outbox, tx);
        paymentService = new PaymentService(idempotency, payments, orders, stock, outbox, tx);
        publisher = new OutboxPublisher(outbox, bus);
        notifications = new NotificationService(bus);
    }

    public void seed() {
        products.add(new Product(1, "Wireless Mouse", 2999, 5));
        products.add(new Product(2, "Mechanical Keyboard", 7999, 2));
        products.add(new Product(3, "4K Monitor", 29999, 1));
        products.add(new Product(4, "USB-C Cable", 999, 10));
    }

    public void reset() {
        build(0);
        seed();
    }
}
