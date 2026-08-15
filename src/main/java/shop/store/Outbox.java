package shop.store;

import shop.events.EventType;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public final class Outbox {

    public enum OutboxStatus {
        PENDING,
        PUBLISHED
    }

    public static final class OutboxRow {
        private final long id;
        private final EventType eventType;
        private final String topic;
        private final long orderId;
        private final String payload;
        private volatile OutboxStatus status;
        private final long createdAt;
        private volatile long publishedAt;

        OutboxRow(long id, EventType eventType, String topic, long orderId, String payload) {
            this.id = id;
            this.eventType = eventType;
            this.topic = topic;
            this.orderId = orderId;
            this.payload = payload;
            this.status = OutboxStatus.PENDING;
            this.createdAt = System.currentTimeMillis();
        }

        public long getId() {
            return id;
        }

        public EventType getEventType() {
            return eventType;
        }

        public String getTopic() {
            return topic;
        }

        public long getOrderId() {
            return orderId;
        }

        public String getPayload() {
            return payload;
        }

        public OutboxStatus getStatus() {
            return status;
        }

        public long getCreatedAt() {
            return createdAt;
        }

        public long getPublishedAt() {
            return publishedAt;
        }

        void markPublished() {
            this.status = OutboxStatus.PUBLISHED;
            this.publishedAt = System.currentTimeMillis();
        }
    }

    private final List<OutboxRow> rows = new ArrayList<>();
    private final AtomicLong nextId = new AtomicLong(1);

    public OutboxRow append(EventType eventType, String topic, long orderId, String payload) {
        synchronized (rows) {
            OutboxRow row = new OutboxRow(nextId.getAndIncrement(), eventType, topic, orderId, payload);
            rows.add(row);
            return row;
        }
    }

    public List<OutboxRow> pending() {
        synchronized (rows) {
            return rows.stream().filter(r -> r.status == OutboxStatus.PENDING).toList();
        }
    }

    public void markPublished(long id) {
        synchronized (rows) {
            for (OutboxRow r : rows) {
                if (r.id == id) {
                    r.markPublished();
                    return;
                }
            }
        }
    }

    public List<OutboxRow> all() {
        synchronized (rows) {
            return List.copyOf(rows);
        }
    }

    public int pendingCount() {
        synchronized (rows) {
            return (int) rows.stream().filter(r -> r.status == OutboxStatus.PENDING).count();
        }
    }

    public int total() {
        synchronized (rows) {
            return rows.size();
        }
    }
}
