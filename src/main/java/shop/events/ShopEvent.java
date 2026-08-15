package shop.events;

public final class ShopEvent {

    private final EventType type;
    private final long orderId;
    private final String topic;
    private final String payload;
    private final long publishedAt;

    public ShopEvent(EventType type, long orderId, String topic, String payload) {
        this.type = type;
        this.orderId = orderId;
        this.topic = topic;
        this.payload = payload;
        this.publishedAt = System.currentTimeMillis();
    }

    public EventType getType() {
        return type;
    }

    public long getOrderId() {
        return orderId;
    }

    public String getTopic() {
        return topic;
    }

    public String getPayload() {
        return payload;
    }

    public long getPublishedAt() {
        return publishedAt;
    }
}
