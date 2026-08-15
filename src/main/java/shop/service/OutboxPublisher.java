package shop.service;

import shop.events.EventBus;
import shop.events.EventType;
import shop.events.ShopEvent;
import shop.store.Outbox;
import shop.store.Outbox.OutboxRow;

import java.util.concurrent.atomic.AtomicLong;

public final class OutboxPublisher {

    private final Outbox outbox;
    private final EventBus bus;
    private final AtomicLong publishedCount = new AtomicLong();
    private volatile boolean failPublish;

    public OutboxPublisher(Outbox outbox, EventBus bus) {
        this.outbox = outbox;
        this.bus = bus;
    }

    public int publishPending() {
        int n = 0;
        for (OutboxRow row : outbox.pending()) {
            if (failPublish) {
                break;
            }
            ShopEvent event = new ShopEvent(row.getEventType(), row.getOrderId(), row.getTopic(), row.getPayload());
            bus.publish(row.getTopic(), event);
            outbox.markPublished(row.getId());
            publishedCount.incrementAndGet();
            n++;
        }
        return n;
    }

    public void setFailPublish(boolean failPublish) {
        this.failPublish = failPublish;
    }

    public boolean isFailPublish() {
        return failPublish;
    }

    public long getPublishedCount() {
        return publishedCount.get();
    }
}
