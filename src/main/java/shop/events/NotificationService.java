package shop.events;

import java.util.concurrent.atomic.AtomicLong;

public final class NotificationService {

    private final AtomicLong emailsSent = new AtomicLong();

    public NotificationService(EventBus bus) {
        bus.subscribe(EventBus.TOPIC_ORDERS, this::handle);
    }

    private void handle(ShopEvent event) {
        emailsSent.incrementAndGet();
        System.out.println("[notifications] " + emailFor(event) + " -> " + event.getPayload());
    }

    private String emailFor(ShopEvent event) {
        switch (event.getType()) {
            case ORDER_PLACED:
                return "would send email to customer about order placed";
            case ORDER_PAID:
                return "would send email to customer about payment received";
            case ORDER_SHIPPED:
                return "would send email to customer about shipment";
            case ORDER_DELIVERED:
                return "would send email to customer about delivery";
            case ORDER_CANCELLED:
            case PAYMENT_FAILED:
                return "would send email to customer about cancellation";
            case STOCK_RELEASED:
                return "would notify warehouse about returned stock";
            default:
                return "would send email";
        }
    }

    public long getEmailsSent() {
        return emailsSent.get();
    }
}
