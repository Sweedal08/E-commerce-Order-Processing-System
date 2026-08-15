package shop.model;

import java.util.List;

public final class Order {

    private final long id;
    private final String customerId;
    private final List<OrderItem> items;
    private final int totalCents;
    private final long createdAt;
    private volatile OrderStatus status;
    private volatile long updatedAt;

    public Order(long id, String customerId, List<OrderItem> items, int totalCents) {
        this.id = id;
        this.customerId = customerId;
        this.items = List.copyOf(items);
        this.totalCents = totalCents;
        this.createdAt = System.currentTimeMillis();
        this.status = OrderStatus.PLACED;
        this.updatedAt = this.createdAt;
    }

    public long getId() {
        return id;
    }

    public String getCustomerId() {
        return customerId;
    }

    public List<OrderItem> getItems() {
        return items;
    }

    public int getTotalCents() {
        return totalCents;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setStatus(OrderStatus status) {
        this.status = status;
        this.updatedAt = System.currentTimeMillis();
    }
}
